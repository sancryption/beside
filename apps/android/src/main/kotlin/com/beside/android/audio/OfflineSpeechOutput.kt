package com.beside.android.audio

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.beside.core.safety.VoiceTicket

/** Main-thread owner of an installed, offline Android speech voice. */
internal class OfflineSpeechOutput(private val context: Context) : AutoCloseable {
    private val handler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: (() -> Unit)? = null
    private var playing: String? = null
    private var closed = false

    fun prepare() {
        if (tts != null || closed) return
        runCatching {
            tts = TextToSpeech(context) { result ->
                handler.post {
                    if (closed) return@post
                    ready = result == TextToSpeech.SUCCESS && configureVoice()
                    if (!ready) {
                        runCatching { tts?.shutdown() }
                        tts = null
                    }
                    val action = pending
                    pending = null
                    action?.invoke()
                }
            }
        }
    }

    private fun configureVoice(): Boolean = runCatching {
        val service = tts ?: return false
        val voice = service.voices.orEmpty().filter {
            it.locale.language == "en" && !it.isNetworkConnectionRequired &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
        }.minWithOrNull(compareByDescending<Voice> { it.locale.country == "IN" }
            .thenByDescending { it.quality }.thenBy { it.latency }.thenBy { it.name }) ?: return false
        service.setVoice(voice) == TextToSpeech.SUCCESS &&
            service.setAudioAttributes(speechAttributes) == TextToSpeech.SUCCESS
    }.getOrDefault(false)

    fun speak(ticket: VoiceTicket, events: PlaybackEvents) {
        if (ready) {
            speakReady(ticket, events)
        } else {
            prepare()
            if (tts == null) events.finished(false)
            else pending = { speakReady(ticket, events) }
        }
    }

    private fun speakReady(ticket: VoiceTicket, events: PlaybackEvents) {
        val service = tts
        if (!ready || service == null || !events.mayStart()) {
            events.finished(false)
            return
        }
        val id = "${ticket.token.processNamespace}-${ticket.id}"
        val queued = runCatching {
            val listener = service.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String) = emit(utteranceId, events::started)
                override fun onDone(utteranceId: String) = emit(utteranceId) { events.finished(true) }
                @Suppress("OVERRIDE_DEPRECATION")
                override fun onError(utteranceId: String) = emit(utteranceId) { events.finished(false) }
                override fun onStop(utteranceId: String, interrupted: Boolean) =
                    emit(utteranceId) { events.finished(false) }

                private fun emit(utteranceId: String, action: () -> Unit) {
                    handler.post { if (playing == id && utteranceId == id) action() }
                }
            })
            if (listener != TextToSpeech.SUCCESS) return@runCatching false
            playing = id
            service.speak(ticket.speech, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS
        }.getOrDefault(false)
        if (!queued) {
            playing = null
            events.finished(false)
        }
    }

    fun cancel() {
        pending = null
        val wasPlaying = playing != null
        playing = null
        if (wasPlaying) runCatching { tts?.stop() }
    }

    override fun close() {
        closed = true
        cancel()
        runCatching { tts?.shutdown() }
        tts = null
    }
}
