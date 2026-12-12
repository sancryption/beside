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
import android.view.HapticFeedbackConstants
import androidx.core.content.ContextCompat
import com.beside.android.LiveRecognitionTrace
import com.beside.core.safety.CaptureToken
import com.beside.core.safety.CaptureState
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
    WAKE_READY("Hands-free voice is ready."), PAUSED_WAKE("Session paused. Hands-free voice is ready."),
}

internal val speechAttributes: AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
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
    val supportsHandsFree: Boolean get() = false
    fun prepare(finished: (Boolean) -> Unit) = finished(true)
    fun listen(turn: RecognitionTurn, events: RecognitionEvents)
    fun speak(ticket: VoiceTicket, events: PlaybackEvents)
    fun cancel()
    fun cancelInput() = cancel()
    fun watchWakeWord(deadlineNs: Long, duringPlayback: Boolean, ready: () -> Unit,
        finished: (WakeResult) -> Unit) = finished(WakeResult.UNAVAILABLE)
    fun allowGeneralRecognition(allowed: Boolean) = Unit
    fun recognitionLocale(locale: Locale) = Unit
}

internal enum class WakeResult { DETECTED, EXPIRED, UNAVAILABLE }

private const val HANDS_FREE_NS = 10 * 60 * 1_000_000_000L
private const val SPEAKER_TAIL_MS = 350L
internal val wakeWordInOutput = Regex("""\bbe[^\p{L}]*side\b""", RegexOption.IGNORE_CASE)

/** Main-thread owner. Only the wake detector may listen during output. */
internal class VoiceController(
    private val activity: Activity,
    private val boundary: SessionBoundary,
    private val onState: (VoiceState, Float) -> Unit,
    private val onCommand: () -> Unit,
    private val requestVisualText: (VisualRequest) -> (() -> Unit)? = { null },
    private val engine: VoiceEngine = createVoiceEngine(activity),
) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private val manager = activity.getSystemService(AudioManager::class.java)
    private var visual: VisualRequest? = null
    private var cancelVisualText: (() -> Unit)? = null

    fun recognitionLocale(locale: Locale) { engine.recognitionLocale(locale) }
    private class Initialization(val token: CaptureToken)
    private var initialization: Initialization? = null
    private var turn: RecognitionTurn? = null
    private var ticket: VoiceTicket? = null
    private var timer: Runnable? = null
    private var continuation: Runnable? = null
    private var expiry: Runnable? = null
    private var wakeAttempt: Any? = null
    private var handsFreeToken: CaptureToken? = null
    private var handsFreeDeadlineNs = 0L
    private var focus: AudioFocusRequest? = null
    private var nextListenMs = 0L
    private var lastLevelMs = 0L
    private var state = VoiceState.IDLE

    fun permitted() = ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

    val supportsHandsFree get() = engine.supportsHandsFree

    fun hasConsent(token: CaptureToken?) =
        token != null && permitted() && boundary.hasVoiceConsent(token)

    fun handsFreeEnabled(token: CaptureToken?) = token != null && handsFreeToken == token &&
        SystemClock.elapsedRealtimeNanos() < handsFreeDeadlineNs &&
        permitted() && boundary.hasHandsFreeConsent(token)

    fun consent(token: CaptureToken, allowGeneralRecognition: Boolean = false, handsFree: Boolean = false): Boolean {
        if (!permitted() || (handsFree && !supportsHandsFree)) return false
        if (!boundary.consentToVoice(token, handsFree)) return false
        engine.allowGeneralRecognition(allowGeneralRecognition)
        clearHandsFree()
        if (handsFree) {
            handsFreeToken = token
            handsFreeDeadlineNs = SystemClock.elapsedRealtimeNanos() + HANDS_FREE_NS
            expiry = Runnable { revoke(); onCommand() }.also {
                main.postDelayed(it, HANDS_FREE_NS / 1_000_000L)
            }
        }
        return true
    }

    fun startHandsFree(token: CaptureToken) = prepareInput(token, wakeOnly = true)

    fun listen(token: CaptureToken) {
        clearContinuation()
        stopWake()
        prepareInput(token, wakeOnly = false)
    }

    private fun prepareInput(token: CaptureToken, wakeOnly: Boolean) {
        if (!permitted()) { revoke(); publish(VoiceState.UNAVAILABLE); return }
        if (!hasConsent(token)) return
        if (initialization != null || turn != null || ticket != null || visual != null) return
        val wait = nextListenMs - SystemClock.elapsedRealtime()
        if (wait > 0L) {
            clearContinuation()
            continuation = Runnable {
                continuation = null
                prepareInput(token, wakeOnly)
            }.also { main.postDelayed(it, wait) }
            return
        }
        val attempt = Initialization(token)
        initialization = attempt
        publish(VoiceState.OPENING)
        schedule(SystemClock.elapsedRealtimeNanos() + 30_000_000_000L) {
            if (initialization === attempt) { revoke(); publish(VoiceState.UNAVAILABLE) }
        }
        engine.prepare { ready ->
            onMain {
                if (initialization === attempt) {
                    initialization = null
                    clearTimer()
                    if (ready && hasConsent(token)) {
                        if (wakeOnly) watchWake(token) else openInput(token, "manual")
                    } else {
                        revoke()
                        publish(VoiceState.UNAVAILABLE)
                    }
                }
            }
        }
    }

    private fun openInput(token: CaptureToken, mode: String) {
        val input = boundary.beginRecognition(token, engine.model)
        if (input == null) {
            publish(VoiceState.IDLE)
            return
        }
        turn = input
        LiveRecognitionTrace.write { "speech turn=${input.id} opened mode=$mode" }
        var endpointNs: Long? = null
        schedule(input.deadlineNs) {
            if (turn === input) {
                LiveRecognitionTrace.write { "speech turn=${input.id} expired mode=$mode" }
                cancel()
                if (handsFreeEnabled(token)) continueAfter(token, followUp = false)
                else publish(VoiceState.NO_SPEECH)
            }
        }
        engine.listen(input, object : RecognitionEvents {
            override fun listening() = withInput(input) {
                publish(VoiceState.LISTENING)
                if (handsFreeEnabled(token))
                    activity.window.decorView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            }
            override fun level(value: Float) = withInput(input) { meter(VoiceState.LISTENING, value) }
            override fun partial(text: String) {
                if (text.isNotBlank()) withInput(input) {
                    boundary.receiveTranscript(TranscriptCandidate(input, SystemClock.elapsedRealtimeNanos(),
                        listOf(text.take(128)), final = false))
                }
            }
            override fun processing() = withInput(input) {
                endpointNs = SystemClock.elapsedRealtimeNanos()
                publish(VoiceState.PROCESSING)
            }
            override fun result(alternatives: List<String>) = withInput(input) {
                turn = null
                clearTimer()
                val recognizedNs = SystemClock.elapsedRealtimeNanos()
                val output = boundary.receiveTranscript(TranscriptCandidate(input, recognizedNs,
                    alternatives, final = true))
                val pending = boundary.pendingVisualRequest(input.token)
                LiveRecognitionTrace.write {
                    "speech turn=${input.id} transcript=${alternatives.take(3).map(LiveRecognitionTrace::text)} " +
                        "intent=${pending?.intentName ?: output?.message} subject=${pending?.searchLabel} " +
                        "request=${pending?.id} listenToResultMs=${LiveRecognitionTrace.ms(recognizedNs - input.openedNs)} " +
                        "endpointToResultMs=${endpointNs?.let { LiveRecognitionTrace.ms(recognizedNs - it) }}"
                }
                boundary.endRecognition(input)
                val currentToken = boundary.snapshot().token
                if (handsFreeToken == input.token && currentToken != null && boundary.hasHandsFreeConsent(currentToken))
                    handsFreeToken = currentToken
                publish(if (alternatives.all(String::isBlank)) VoiceState.NO_SPEECH else VoiceState.IDLE)
                onCommand()
                if (output != null) speak(output, input.id, recognizedNs, endpointNs)
                else {
                    if (pending != null) awaitVisual(pending, input.id, recognizedNs, endpointNs)
                    else if (handsFreeEnabled(currentToken)) continueAfter(requireNotNull(currentToken), followUp = false)
                }
            }
            override fun failed(unavailable: Boolean) = withInput(input) {
                LiveRecognitionTrace.write { "speech turn=${input.id} failed=true unavailable=$unavailable" }
                cancel()
                if (unavailable) {
                    revoke()
                    publish(VoiceState.UNAVAILABLE)
                } else if (handsFreeEnabled(token)) continueAfter(token, followUp = false)
                else publish(VoiceState.NO_SPEECH)
            }
        })
    }

    private fun awaitVisual(request: VisualRequest, turnId: Long, recognizedNs: Long, endpointNs: Long?) {
        visual = request
        if (request.needsText) cancelVisualText = requestVisualText(request)
        publish(VoiceState.PROCESSING)
        pollVisual(request, turnId, recognizedNs, endpointNs)
    }

    private fun pollVisual(request: VisualRequest, turnId: Long, recognizedNs: Long, endpointNs: Long?) {
        if (visual !== request) return
        if (!permitted()) { revoke(); publish(VoiceState.UNAVAILABLE); return }
        val output = boundary.pollVisualRequest(request, if (LiveRecognitionTrace.enabled) { detail ->
            LiveRecognitionTrace.write { "responseInputs $detail" }
        } else null)
        if (output != null || boundary.pendingVisualRequest(request.token) !== request) {
            visual = null
            cancelVisualText?.invoke()
            cancelVisualText = null
            clearTimer()
            if (output == null) {
                publish(VoiceState.IDLE)
                if (handsFreeEnabled(request.token)) continueAfter(request.token, followUp = false)
            } else speak(output, turnId, recognizedNs, endpointNs, request.needsText)
            return
        }
        schedule(minOf(request.deadlineNs, SystemClock.elapsedRealtimeNanos() + 40_000_000L)) {
            pollVisual(request, turnId, recognizedNs, endpointNs)
        }
    }

    fun cancel(showInterruption: Boolean = false) {
        if (initialization != null || turn != null || ticket != null || visual != null)
            nextListenMs = SystemClock.elapsedRealtime() + SPEAKER_TAIL_MS
        clearContinuation()
        wakeAttempt = null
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

    fun interrupt() {
        val token = handsFreeToken
        cancel(showInterruption = true)
        if (token != null && handsFreeEnabled(token)) continueAfter(token, followUp = false)
    }

    fun reconcile(token: CaptureToken?) {
        val armed = handsFreeToken
        if (armed != null && (armed != token || !handsFreeEnabled(armed))) {
            revoke()
            return
        }
        if (!permitted() || initialization?.let { it.token != token } == true ||
            (turn != null && turn?.token != token) ||
            ticket?.let { it.token != token || !boundary.ownsVoice(it) } == true ||
            visual?.let { it.token != token || boundary.pendingVisualRequest(it.token) !== it } == true) {
            if (initialization != null || turn != null || ticket != null || visual != null) {
                cancel(showInterruption = true)
                if (token != null && handsFreeEnabled(token)) continueAfter(token, followUp = false)
            }
            if (!permitted()) boundary.revokeVoice()
        }
    }

    fun revoke() {
        clearHandsFree()
        boundary.revokeVoice()
        engine.allowGeneralRecognition(false)
        cancel()
    }

    override fun close() {
        revoke()
        engine.close()
    }

    private fun speak(output: VoiceTicket, turnId: Long, recognizedNs: Long, endpointNs: Long?, redact: Boolean = false) {
        fun recover(): Boolean {
            if (!permitted()) return false
            val request = boundary.refreshVisualAnswer(output) ?: return false
            LiveRecognitionTrace.write { "playback turn=$turnId ticket=${output.id} evidenceInvalidated retry=${request.id}" }
            // The boundary already replaced the ticket with a fresh request. Cancel only the old playback here.
            ticket = null
            stopWake()
            engine.cancel()
            abandonFocus()
            awaitVisual(request, turnId, recognizedNs, endpointNs)
            return true
        }
        if (!permitted() || !boundary.acceptVoice(output)) {
            if (recover()) return
            boundary.interruptVoice()
            publish(VoiceState.UNAVAILABLE)
            if (handsFreeEnabled(output.token)) continueAfter(output.token, followUp = false)
            return
        }
        ticket = output
        publish(VoiceState.PROCESSING)
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(speechAttributes)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change ->
                if (change < 0 && ticket === output) revoke()
            }, main).build()
        if (manager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            cancel()
            publish(VoiceState.UNAVAILABLE)
            if (handsFreeEnabled(output.token)) continueAfter(output.token, followUp = false)
            return
        }
        focus = request
        fun scheduleFinish() = schedule(output.finishByNs) {
            if (ticket === output) {
                boundary.acknowledgeVoice(output, VoiceDelivery.UNKNOWN)
                interrupt()
            }
        }
        if (output.hasVisualEvidence) {
            schedule(output.startByNs) {
                if (ticket === output && !recover()) interrupt()
            }
        } else scheduleFinish()
        engine.speak(output, object : PlaybackEvents {
            // Native workers call this immediately before submitting the first sample.
            override fun mayStart() = permitted() && boundary.commitVoiceStart(output)
            override fun applicable() = permitted() && boundary.ownsVoice(output)
            override fun level(value: Float) = withOutput(output) { meter(VoiceState.SPEAKING, value) }
            override fun started() = withOutput(output) {
                if (state == VoiceState.SPEAKING) return@withOutput
                if (boundary.acknowledgeVoice(output, VoiceDelivery.STARTED)) {
                    scheduleFinish()
                    LiveRecognitionTrace.write {
                        val now = SystemClock.elapsedRealtimeNanos()
                        val speech = if (redact) "[local text reading]" else LiveRecognitionTrace.text(output.speech)
                        "playback turn=$turnId ticket=${output.id} outcome=${output.message} speech=$speech " +
                            "resultToPlaybackMs=${LiveRecognitionTrace.ms(now - recognizedNs)} " +
                            "endpointToPlaybackMs=${endpointNs?.let { LiveRecognitionTrace.ms(now - it) }}"
                    }
                    publish(VoiceState.SPEAKING)
                    if (handsFreeEnabled(output.token) && !wakeWordInOutput.containsMatchIn(output.speech))
                        watchWake(output.token, output)
                } else if (!recover()) interrupt()
            }
            override fun finished(success: Boolean) = withOutput(output) {
                if (!success && recover()) return@withOutput
                val completed = success && boundary.acknowledgeVoice(output, VoiceDelivery.COMPLETED)
                LiveRecognitionTrace.write { "playback turn=$turnId ticket=${output.id} completed=$completed" }
                if (!completed) boundary.acknowledgeVoice(output, VoiceDelivery.UNKNOWN)
                cancel()
                if (!completed) publish(VoiceState.UNAVAILABLE)
                if (handsFreeEnabled(output.token)) continueAfter(output.token, followUp = completed)
            }
        })
    }

    private fun watchWake(token: CaptureToken, output: VoiceTicket? = null) {
        if (!handsFreeEnabled(token)) return
        val attempt = Any()
        wakeAttempt = attempt
        engine.watchWakeWord(handsFreeDeadlineNs, output != null, ready = {
            onMain {
                if (wakeAttempt === attempt && output == null && handsFreeEnabled(token)) {
                    publish(if (boundary.snapshot().state == CaptureState.PAUSED)
                        VoiceState.PAUSED_WAKE else VoiceState.WAKE_READY)
                }
            }
        }, finished = { result ->
            onMain {
                if (wakeAttempt !== attempt) return@onMain
                wakeAttempt = null
                if (!handsFreeEnabled(token)) {
                    revoke()
                    return@onMain
                }
                if (result == WakeResult.DETECTED) {
                    if (output == null) openInput(token, "wake")
                    else if (ticket === output && boundary.ownsVoice(output)) {
                        // Discard all playback-era audio before starting a command stream.
                        cancel(showInterruption = true)
                        continueAfter(token, followUp = true)
                    }
                } else if (output == null) {
                    revoke()
                    if (result == WakeResult.UNAVAILABLE) publish(VoiceState.UNAVAILABLE)
                }
            }
        })
    }

    private fun continueAfter(token: CaptureToken, followUp: Boolean) {
        clearContinuation()
        continuation = Runnable {
            continuation = null
            if (handsFreeEnabled(token)) {
                if (followUp) openInput(token, "follow-up") else watchWake(token)
            }
        }.also { main.postDelayed(it, (nextListenMs - SystemClock.elapsedRealtime()).coerceAtLeast(0)) }
    }

    private fun stopWake() {
        if (wakeAttempt == null) return
        wakeAttempt = null
        engine.cancelInput()
    }

    private fun clearContinuation() {
        continuation?.let(main::removeCallbacks)
        continuation = null
    }

    private fun clearHandsFree() {
        expiry?.let(main::removeCallbacks)
        expiry = null
        handsFreeToken = null
        handsFreeDeadlineNs = 0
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
