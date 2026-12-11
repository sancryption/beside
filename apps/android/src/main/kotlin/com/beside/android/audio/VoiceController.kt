package com.beside.android.audio

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.beside.core.safety.CaptureToken
import com.beside.core.safety.RecognitionTurn
import com.beside.core.safety.SessionBoundary
import com.beside.core.safety.TranscriptCandidate
import com.beside.core.safety.VoiceDelivery
import com.beside.core.safety.VoiceTicket
import com.beside.core.safety.VisualRequest
import java.util.Locale

enum class VoiceState(val label: String?) {
    IDLE(null), OPENING("Opening local voice."), LISTENING("Listening."), PROCESSING("Processing speech."),
    SPEAKING("Speaking."), INTERRUPTED("Voice interrupted."), UNAVAILABLE("Local voice unavailable."),
    NO_SPEECH("No supported speech detected."),
}

internal val speechAttributes: AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

internal interface RecognitionEvents {
    fun listening()
    fun level(value: Float)
    fun partial(text: String)
    fun processing()
    fun result(alternatives: List<String>)
    fun failed(unavailable: Boolean)
}

internal interface PlaybackEvents {
    fun mayStart(): Boolean
    fun applicable(): Boolean
    fun level(value: Float)
    fun started()
    fun finished(success: Boolean)
}

internal interface VoiceEngine : AutoCloseable {
    val model: String
    fun prepare(finished: (Boolean) -> Unit) = finished(true)
    fun listen(turn: RecognitionTurn, events: RecognitionEvents)
    fun speak(ticket: VoiceTicket, events: PlaybackEvents)
    fun cancel()
    fun allowGeneralRecognition(allowed: Boolean) = Unit
    fun recognitionLocale(locale: Locale) = Unit
}

/** Activity/main-thread owner. Each turn has one input or one output and one deadline timer. */
internal class VoiceController(
    private val activity: Activity,
    private val boundary: SessionBoundary,
    private val onState: (VoiceState, Float) -> Unit,
    private val onCommand: () -> Unit,
    private val requestVisualText: (VisualRequest) -> (() -> Unit)? = { null },
) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private val manager = activity.getSystemService(AudioManager::class.java)
    private val engine = createVoiceEngine(activity)
    private var visual: VisualRequest? = null
    private var cancelVisualText: (() -> Unit)? = null

    fun recognitionLocale(locale: Locale) { engine.recognitionLocale(locale) }
    private class Initialization(val token: CaptureToken)
    private var initialization: Initialization? = null
    private var turn: RecognitionTurn? = null
    private var ticket: VoiceTicket? = null
    private var timer: Runnable? = null
    private var focus: AudioFocusRequest? = null
    private var nextListenMs = 0L
    private var lastLevelMs = 0L
    private var state = VoiceState.IDLE

    fun permitted() = ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

    fun consent(token: CaptureToken, allowGeneralRecognition: Boolean = false): Boolean {
        engine.allowGeneralRecognition(allowGeneralRecognition)
        return permitted() && boundary.consentToVoice(token)
    }

    fun listen(token: CaptureToken) {
        if (!permitted()) { revoke(); publish(VoiceState.UNAVAILABLE); return }
        if (initialization != null || turn != null || ticket != null || visual != null ||
            SystemClock.elapsedRealtime() < nextListenMs) return
        val attempt = Initialization(token)
        initialization = attempt
        publish(VoiceState.OPENING)
        schedule(SystemClock.elapsedRealtimeNanos() + 30_000_000_000L) {
            if (initialization === attempt) { cancel(); publish(VoiceState.UNAVAILABLE) }
        }
        engine.prepare { ready ->
            onMain {
                if (initialization === attempt) {
                    initialization = null
                    clearTimer()
                    if (ready && permitted()) openInput(token) else {
                        revoke()
                        publish(VoiceState.UNAVAILABLE)
                    }
                }
            }
        }
    }

    private fun openInput(token: CaptureToken) {
        val input = boundary.beginRecognition(token, engine.model)
        if (input == null) {
            publish(VoiceState.IDLE)
            return
        }
        turn = input
        schedule(input.deadlineNs) {
            if (turn === input) { cancel(); publish(VoiceState.NO_SPEECH) }
        }
        engine.listen(input, object : RecognitionEvents {
            override fun listening() = withInput(input) { publish(VoiceState.LISTENING) }
            override fun level(value: Float) = withInput(input) { meter(VoiceState.LISTENING, value) }
            override fun partial(text: String) {
                if (text.isNotBlank()) withInput(input) {
                    boundary.receiveTranscript(TranscriptCandidate(input, SystemClock.elapsedRealtimeNanos(),
                        listOf(text.take(128)), final = false))
                }
            }
            override fun processing() = withInput(input) { publish(VoiceState.PROCESSING) }
            override fun result(alternatives: List<String>) = withInput(input) {
                turn = null
                clearTimer()
                val output = boundary.receiveTranscript(TranscriptCandidate(input, SystemClock.elapsedRealtimeNanos(),
                    alternatives, final = true))
                boundary.endRecognition(input)
                publish(if (alternatives.all(String::isBlank)) VoiceState.NO_SPEECH else VoiceState.IDLE)
                onCommand()
                if (output != null) speak(output)
                else boundary.pendingVisualRequest(input.token)?.let(::awaitVisual)
            }
            override fun failed(unavailable: Boolean) = withInput(input) {
                cancel()
                publish(if (unavailable) VoiceState.UNAVAILABLE else VoiceState.NO_SPEECH)
            }
        })
    }

    private fun awaitVisual(request: VisualRequest) {
        visual = request
        if (request.needsText) cancelVisualText = requestVisualText(request)
        publish(VoiceState.PROCESSING)
        pollVisual(request)
    }

    private fun pollVisual(request: VisualRequest) {
        if (visual !== request) return
        if (!permitted()) { revoke(); publish(VoiceState.UNAVAILABLE); return }
        val output = boundary.pollVisualRequest(request)
        if (output != null || boundary.pendingVisualRequest(request.token) !== request) {
            visual = null
            cancelVisualText?.invoke()
            cancelVisualText = null
            clearTimer()
            if (output == null) publish(VoiceState.IDLE) else speak(output)
            return
        }
        schedule(minOf(request.deadlineNs, SystemClock.elapsedRealtimeNanos() + 125_000_000L)) {
            pollVisual(request)
        }
    }

    fun cancel(showInterruption: Boolean = false) {
        if (initialization != null || turn != null || ticket != null || visual != null)
            nextListenMs = SystemClock.elapsedRealtime() + 350
        initialization = null
        turn?.let(boundary::endRecognition)
        turn = null
        if (ticket != null || visual != null) boundary.interruptVoice()
        visual = null
        cancelVisualText?.invoke()
        cancelVisualText = null
        ticket = null
        clearTimer()
        engine.cancel()
        abandonFocus()
        publish(if (showInterruption) VoiceState.INTERRUPTED else VoiceState.IDLE)
    }

    fun reconcile(token: CaptureToken?) {
        if (!permitted() || initialization?.let { it.token != token } == true ||
            (turn != null && turn?.token != token) ||
            ticket?.let { it.token != token || !boundary.ownsVoice(it) } == true ||
            visual?.let { it.token != token || boundary.pendingVisualRequest(it.token) !== it } == true) {
            if (initialization != null || turn != null || ticket != null || visual != null) cancel(showInterruption = true)
            if (!permitted()) boundary.revokeVoice()
        }
    }

    fun revoke() {
        boundary.revokeVoice()
        engine.allowGeneralRecognition(false)
        cancel()
    }

    override fun close() {
        revoke()
        engine.close()
    }

    private fun speak(output: VoiceTicket) {
        if (!permitted() || !boundary.acceptVoice(output)) {
            boundary.interruptVoice()
            publish(VoiceState.UNAVAILABLE)
            return
        }
        ticket = output
        publish(VoiceState.PROCESSING)
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(speechAttributes)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change ->
                if (change < 0 && ticket === output) cancel(showInterruption = true)
            }, main).build()
        if (manager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            cancel()
            publish(VoiceState.UNAVAILABLE)
            return
        }
        focus = request
        schedule(output.finishByNs) {
            if (ticket === output) {
                boundary.acknowledgeVoice(output, VoiceDelivery.UNKNOWN)
                cancel(showInterruption = true)
            }
        }
        engine.speak(output, object : PlaybackEvents {
            // Native workers call this immediately before submitting the first sample.
            override fun mayStart() = permitted() && boundary.commitVoiceStart(output)
            override fun applicable() = permitted() && boundary.ownsVoice(output)
            override fun level(value: Float) = withOutput(output) { meter(VoiceState.SPEAKING, value) }
            override fun started() = withOutput(output) {
                if (state == VoiceState.SPEAKING) return@withOutput
                if (boundary.acknowledgeVoice(output, VoiceDelivery.STARTED)) publish(VoiceState.SPEAKING)
                else cancel(showInterruption = true)
            }
            override fun finished(success: Boolean) = withOutput(output) {
                val completed = success && boundary.acknowledgeVoice(output, VoiceDelivery.COMPLETED)
                if (!completed) boundary.acknowledgeVoice(output, VoiceDelivery.UNKNOWN)
                cancel()
                if (!completed) publish(VoiceState.UNAVAILABLE)
            }
        })
    }

    private fun withInput(input: RecognitionTurn, block: () -> Unit) {
        onMain {
            if (turn === input) {
                if (permitted()) block() else { revoke(); publish(VoiceState.UNAVAILABLE) }
            }
        }
    }

    private fun withOutput(output: VoiceTicket, block: () -> Unit) {
        onMain {
            if (ticket === output) {
                if (permitted()) block() else { revoke(); publish(VoiceState.UNAVAILABLE) }
            }
        }
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() === main.looper) block() else main.post { block() }
    }

    private fun schedule(deadlineNs: Long, block: () -> Unit) {
        clearTimer()
        timer = Runnable(block).also {
            main.postDelayed(it, ((deadlineNs - SystemClock.elapsedRealtimeNanos()) / 1_000_000 + 1).coerceAtLeast(0))
        }
    }

    private fun clearTimer() {
        timer?.let(main::removeCallbacks)
        timer = null
    }

    private fun abandonFocus() {
        focus?.let(manager::abandonAudioFocusRequest)
        focus = null
    }

    private fun publish(value: VoiceState) {
        state = value
        onState(value, 0f)
    }

    private fun meter(expected: VoiceState, level: Float) {
        val now = SystemClock.elapsedRealtime()
        if (state == expected && now - lastLevelMs >= 100 && level.isFinite()) {
            lastLevelMs = now
            onState(state, level.coerceIn(0f, 1f))
        }
    }
}
