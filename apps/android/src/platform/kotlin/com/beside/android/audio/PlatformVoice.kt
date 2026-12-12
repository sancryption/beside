package com.beside.android.audio

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.beside.core.safety.RecognitionTurn
import com.beside.core.safety.VoiceTicket
import java.util.ArrayList
import java.util.Locale

internal fun createVoiceEngine(context: Context): VoiceEngine = PlatformVoice(context.applicationContext)

internal class PlatformVoice(
    private val context: Context,
    private val onDeviceAvailable: () -> Boolean = {
        Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    },
) : VoiceEngine {
    override val model = "Android SpeechRecognizer / on-device first, offline-preferred fallback (model not exposed)"
    private var recognizer: SpeechRecognizer? = null
    private val output = OfflineSpeechOutput(context)
    private var closed = false
    private var generalRecognitionAllowed = false
    private var locale = Locale.US

    override fun allowGeneralRecognition(allowed: Boolean) { generalRecognitionAllowed = allowed }
    override fun recognitionLocale(locale: Locale) { this.locale = locale }

    override fun listen(turn: RecognitionTurn, events: RecognitionEvents) {
        listen(turn, events, allowOnDevice = true)
    }

    @SuppressLint("MissingPermission")
    private fun listen(turn: RecognitionTurn, events: RecognitionEvents, allowOnDevice: Boolean) {
        if (closed || android.os.SystemClock.elapsedRealtimeNanos() >= turn.deadlineNs) {
            events.failed(true)
            return
        }
        try {
            destroyInput()
            val onDevice = if (allowOnDevice && Build.VERSION.SDK_INT >= 31) {
                try {
                    if (onDeviceAvailable())
                        SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else null
                } catch (_: RuntimeException) { null }
            } else null
            val active = onDevice ?: run {
                if (!generalRecognitionAllowed) { events.failed(true); return }
                if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                    events.failed(true)
                    return
                }
                // The provider may use its network service despite EXTRA_PREFER_OFFLINE.
                SpeechRecognizer.createSpeechRecognizer(context)
            }
            Log.i("BesideVoice", "Recognition mode: ${if (onDevice != null) "on-device" else "general, prefer offline"}")
            recognizer = active
            active.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = current { events.listening() }
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = current { events.level((rmsdB + 2f) / 12f) }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = current { events.processing() }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
                override fun onPartialResults(partialResults: Bundle?) = current {
                    partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.let(events::partial)
                }
                override fun onResults(results: Bundle?) = current {
                    destroyInput()
                    val alternatives = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.take(3).orEmpty()
                    // Diagnose known-command ambiguity without retaining transcript text.
                    val normalized = alternatives.map { it.trim().lowercase(Locale.ROOT).trimEnd('.', '?', '!') }
                    Log.i("BesideVoice", "Recognition candidates=${alternatives.size}; " +
                        "repeat matches=${normalized.count { it == "repeat" }}; help matches=${normalized.count { it == "help" }}")
                    events.result(alternatives)
                }
                override fun onError(error: Int) = current {
                    Log.w("BesideVoice", "Recognition service error: $error")
                    destroyInput()
                    if (onDevice != null && error in setOf(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
                        SpeechRecognizer.ERROR_CLIENT)) {
                        if (generalRecognitionAllowed) listen(turn, events, allowOnDevice = false)
                        else events.failed(true)
                    } else {
                        events.failed(error !in setOf(SpeechRecognizer.ERROR_NO_MATCH,
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
                    }
                }
                private fun current(action: () -> Unit) {
                    if (recognizer === active && !closed &&
                        android.os.SystemClock.elapsedRealtimeNanos() < turn.deadlineNs) action()
                }
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale.toLanguageTag())
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            if (Build.VERSION.SDK_INT >= 33) {
                // Hints aid recognition only; the deterministic interpreter still validates every alternative.
                intent.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(listOf(
                    "repeat", "help", "stop", "hold the session", "continue the session", "cancel the request",
                    "packing", "sorting", "what can you see", "read this", "where is", "what should I do next") +
                    if (onDevice != null) turn.objectVocabulary else emptyList()))
            }
            active.startListening(intent)
        } catch (failure: RuntimeException) {
            Log.w("BesideVoice", "Recognition setup failed: ${failure.javaClass.simpleName}")
            destroyInput()
            events.failed(true)
        }
    }

    override fun prepare(finished: (Boolean) -> Unit) {
        output.prepare()
        finished(true)
    }

    override fun speak(ticket: VoiceTicket, events: PlaybackEvents) = output.speak(ticket, events)

    private fun destroyInput() {
        val input = recognizer
        recognizer = null
        input?.destroy()
    }

    override fun cancel() {
        runCatching { recognizer?.cancel() }
        runCatching { destroyInput() }
        output.cancel()
    }

    override fun close() {
        closed = true
        cancel()
        output.close()
    }
}
