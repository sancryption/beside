package com.beside.android.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.beside.android.LiveRecognitionTrace
import com.beside.core.safety.RecognitionTurn
import com.beside.core.safety.VoiceTicket
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt

internal fun createVoiceEngine(context: Context): VoiceEngine = SherpaVoice(context.applicationContext)

private const val INPUT_RATE = 16_000
private const val FRAME = 512
private const val ASR = "voice/asr"
private const val WAKE = "voice/wake"
private const val KEYWORD = "Hey_Beside"

private class SherpaVoice(private val context: Context) : VoiceEngine {
    override val model = "Sherpa-ONNX 2.0.3 / Zipformer2 English int8 beam"
    override val supportsHandsFree = true
    private val output = OfflineSpeechOutput(context)
    private val worker = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(1), { job -> Thread(job, "Beside local voice") })
    private val active = AtomicReference<Any?>()
    private val captureLock = Any()
    private var recording: AudioRecord? = null
    private var recognizer: OnlineRecognizer? = null
    private var keywordSpotter: KeywordSpotter? = null
    private var detector: Vad? = null
    private val hotwords by lazy {
        context.assets.open("$ASR/tokens.txt").bufferedReader().use { RecognitionHotwords(it.readLines()) }
    }

    override fun prepare(finished: (Boolean) -> Unit) {
        output.prepare()
        val request = Any()
        run(request, { finished(false) }) {
            decoder()
            vad()
            if (active.compareAndSet(request, null)) finished(true)
        }
    }

    override fun listen(turn: RecognitionTurn, events: RecognitionEvents) {
        run(turn, { events.failed(true) }) {
            val result = recognize(turn, events)
            if (active.compareAndSet(turn, null)) events.result(result)
        }
    }

    override fun watchWakeWord(deadlineNs: Long, duringPlayback: Boolean,
        ready: () -> Unit, finished: (WakeResult) -> Unit) {
        val request = Any()
        run(request, { finished(WakeResult.UNAVAILABLE) }) {
            val spotter = spotter()
            var stream = spotter.createStream()
            var streamFrames = 0
            var detected = false
            val opened = try {
                capture(request, deadlineNs, duringPlayback, ready) { samples, _ ->
                    stream.acceptWaveform(samples, INPUT_RATE)
                    while (alive(request, deadlineNs) && spotter.isReady(stream)) {
                        spotter.decode(stream)
                        if (spotter.getResult(stream).keyword == KEYWORD) {
                            detected = true
                            break
                        }
                    }
                    // Fence buffered wake-word features even if native code retains old frames.
                    if (!detected && ++streamFrames == INPUT_RATE * 60 / FRAME) {
                        val next = spotter.createStream()
                        stream.release()
                        stream = next
                        streamFrames = 0
                    }
                    !detected
                }
            } finally { stream.release() }
            if (active.compareAndSet(request, null)) finished(when {
                detected && SystemClock.elapsedRealtimeNanos() < deadlineNs -> WakeResult.DETECTED
                opened -> WakeResult.EXPIRED
                else -> WakeResult.UNAVAILABLE
            })
        }
    }

    override fun speak(ticket: VoiceTicket, events: PlaybackEvents) = output.speak(ticket, events)

    override fun cancelInput() {
        active.set(null)
        worker.queue.clear()
        synchronized(captureLock) {
            recording?.let { runCatching { it.stop() } }
        }
    }

    override fun cancel() {
        cancelInput()
        output.cancel()
    }

    override fun close() {
        cancel()
        output.close()
        worker.execute {
            recognizer?.release()
            keywordSpotter?.release()
            detector?.release()
        }
        worker.shutdown()
    }

    private fun run(owner: Any, onFailure: () -> Unit, operation: () -> Unit) {
        if (!active.compareAndSet(null, owner)) { onFailure(); return }
        try {
            worker.execute {
                if (active.get() !== owner) return@execute
                try {
                    operation()
                } catch (failure: Exception) {
                    Log.w("BesideVoice", "Local input failed: ${failure.javaClass.simpleName}")
                    if (active.compareAndSet(owner, null)) onFailure()
                } catch (failure: LinkageError) {
                    Log.w("BesideVoice", "Local input linkage failed: ${failure.javaClass.simpleName}")
                    if (active.compareAndSet(owner, null)) onFailure()
                }
            }
        } catch (_: RejectedExecutionException) {
            if (active.compareAndSet(owner, null)) onFailure()
        }
    }

    private fun hasPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

    private fun alive(owner: Any, deadlineNs: Long) =
        active.get() === owner && SystemClock.elapsedRealtimeNanos() < deadlineNs

    private fun decoder() = recognizer ?: OnlineRecognizer(context.assets, OnlineRecognizerConfig(
        modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(
                encoder = "$ASR/encoder-epoch-99-avg-1.int8.onnx",
                decoder = "$ASR/decoder-epoch-99-avg-1.int8.onnx",
                joiner = "$ASR/joiner-epoch-99-avg-1.int8.onnx",
            ), tokens = "$ASR/tokens.txt", numThreads = 2, modelType = "zipformer2",
        ), enableEndpoint = false, decodingMethod = "modified_beam_search", maxActivePaths = 4,
        hotwordsFile = "$ASR/hotwords.txt", hotwordsScore = 3.0f,
    )).also { recognizer = it }

    private fun spotter() = keywordSpotter ?: KeywordSpotter(context.assets, KeywordSpotterConfig(
        modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(
                encoder = "$WAKE/encoder.int8.onnx",
                decoder = "$WAKE/decoder.int8.onnx",
                joiner = "$WAKE/joiner.int8.onnx",
            ), tokens = "$WAKE/tokens.txt", numThreads = 1,
        ), keywordsFile = "$WAKE/keywords.txt", maxActivePaths = 8, numTrailingBlanks = 1,
    )).also { keywordSpotter = it }

    private fun vad() = detector ?: Vad(context.assets, VadModelConfig(
        sileroVadModelConfig = SileroVadModelConfig(model = "voice/vad/silero_vad.onnx",
            windowSize = FRAME, minSpeechDuration = .16f, minSilenceDuration = .65f,
            maxSpeechDuration = 20f),
        numThreads = 1,
    )).also { detector = it }

    private fun recognize(turn: RecognitionTurn, events: RecognitionEvents): List<String> {
        val asr = decoder()
        val vad = vad()
        val contextWords = if (turn.objectVocabulary.isEmpty()) "" else hotwords.encode(turn.objectVocabulary)
        val stream = asr.createStream(contextWords)
        var partial = ""
        var complete = false
        var speechSeen = false
        var lastMeter = 0L
        fun decode() {
            while (alive(turn, turn.deadlineNs) && asr.isReady(stream)) asr.decode(stream)
        }
        try {
            vad.reset()
            check(capture(turn, turn.deadlineNs, false, events::listening) { samples, elapsedNs ->
                vad.acceptWaveform(samples)
                speechSeen = speechSeen || vad.isSpeechDetected() || !vad.empty()
                stream.acceptWaveform(samples, INPUT_RATE)
                decode()
                if (speechSeen) {
                    val text = asr.getResult(stream).text.trim().take(129)
                    if (text != partial) { partial = text; events.partial(text) }
                }
                if (elapsedNs - lastMeter >= 100_000_000L) {
                    lastMeter = elapsedNs
                    val energy = samples.fold(0f) { sum, sample -> sum + sample * sample }
                    events.level((sqrt(energy / FRAME) * 4).coerceAtMost(1f))
                }
                complete = speechSeen && !vad.empty()
                !complete && (speechSeen || elapsedNs < 5_000_000_000L)
            })
            // A timed out or discontinuous turn may end mid-sentence. Only a VAD endpoint can commit.
            if (!complete || !alive(turn, turn.deadlineNs)) return emptyList()
            events.processing()
            stream.acceptWaveform(FloatArray(INPUT_RATE / 3), INPUT_RATE)
            stream.inputFinished()
            decode()
            if (!alive(turn, turn.deadlineNs)) return emptyList()
            val result = asr.getResult(stream).text.trim().takeIf { it.length in 1..128 }
            LiveRecognitionTrace.write { "asr turn=${turn.id} endpoint=$complete contextWords=${if (contextWords.isEmpty()) 0 else contextWords.count { it == '/' } + 1}" }
            return listOfNotNull(result)
        } finally {
            vad.reset()
            stream.release()
        }
    }

    @SuppressLint("MissingPermission")
    private fun capture(owner: Any, deadlineNs: Long, duringPlayback: Boolean,
        ready: () -> Unit, frame: (FloatArray, Long) -> Boolean): Boolean {
        if (!alive(owner, deadlineNs) || !hasPermission()) return false
        val minBytes = AudioRecord.getMinBufferSize(INPUT_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT)
        check(minBytes in 1..INPUT_RATE * 2)
        val source = if (duringPlayback) MediaRecorder.AudioSource.VOICE_COMMUNICATION
            else MediaRecorder.AudioSource.VOICE_RECOGNITION
        val record = AudioRecord(source, INPUT_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minBytes, FRAME * 8))
        var echo: AcousticEchoCanceler? = null
        val pcm = ShortArray(FRAME)
        val samples = FloatArray(FRAME)
        try {
            check(record.state == AudioRecord.STATE_INITIALIZED)
            if (duringPlayback) {
                if (!AcousticEchoCanceler.isAvailable()) return false
                echo = AcousticEchoCanceler.create(record.audioSessionId)
                if (echo == null || !echo.hasControl() ||
                    echo.setEnabled(true) != AcousticEchoCanceler.SUCCESS || !echo.enabled) return false
            }
            synchronized(captureLock) {
                if (!alive(owner, deadlineNs) || !hasPermission()) return false
                record.startRecording()
                check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                recording = record
            }
            val start = SystemClock.elapsedRealtimeNanos()
            var sampleCount = 0L
            var filled = 0
            ready()
            while (alive(owner, deadlineNs) && hasPermission()) {
                val size = record.read(pcm, filled, FRAME - filled, AudioRecord.READ_NON_BLOCKING)
                if (size < 0) {
                    check(!alive(owner, deadlineNs))
                    return true
                }
                filled += size
                sampleCount += size
                val elapsed = SystemClock.elapsedRealtimeNanos() - start
                check(elapsed - sampleCount * 1_000_000_000L / INPUT_RATE < 400_000_000L)
                if (filled == FRAME) {
                    if (echo != null && (!echo.hasControl() || !echo.enabled)) return false
                    for (index in pcm.indices) samples[index] = pcm[index] / 32768f
                    filled = 0
                    if (!frame(samples, elapsed)) break
                } else if (size == 0) {
                    Thread.sleep(8)
                }
            }
            check(hasPermission())
            return true
        } finally {
            pcm.fill(0)
            samples.fill(0f)
            synchronized(captureLock) {
                if (recording === record) recording = null
                try {
                    runCatching { echo?.release() }
                    if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
                } finally { record.release() }
            }
        }
    }
}
