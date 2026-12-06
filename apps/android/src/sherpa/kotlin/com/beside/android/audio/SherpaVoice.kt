package com.beside.android.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.beside.core.safety.RecognitionTurn
import com.beside.core.safety.VoiceTicket
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt

internal fun createVoiceEngine(context: Context): VoiceEngine = SherpaVoice(context.applicationContext)

private const val INPUT_RATE = 16_000
private const val CHUNK = 320
private const val SPEAKER_ID = 2 // bf_vale, British English
private const val ASR = "voice/asr"
private const val TTS = "voice/tts"

/** One bounded worker owns both CPU models, the native stream, and all PCM buffers. */
private class SherpaVoice(private val context: Context) : VoiceEngine {
    override val model = "Sherpa-ONNX 2.0.3 / Zipformer2-en-2023-06-26 chunk16 left64 int8"
    private val worker = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(1), { job -> Thread(job, "Beside local voice") })
    private val active = AtomicReference<Any?>()
    private val captureLock = Any()
    private val playbackLock = Any()
    private var recording: AudioRecord? = null
    private var playing: AudioTrack? = null
    private var recognizer: OnlineRecognizer? = null
    private var tts: OfflineTts? = null

    override fun prepare(finished: (Boolean) -> Unit) {
        val request = Any()
        run(request, { finished(false) }) {
            decoder()
            // Keep cold model loading inside the existing preparation deadline,
            // before an authorized utterance's shorter start deadline is issued.
            if (active.get() !== request) return@run
            if (tts == null) tts = newSynthesizer()
            if (active.compareAndSet(request, null)) finished(true)
        }
    }

    override fun listen(turn: RecognitionTurn, events: RecognitionEvents) {
        run(turn, { events.failed(true) }) {
            val result = capture(turn, events)
            if (active.compareAndSet(turn, null)) events.result(result)
        }
    }

    override fun speak(ticket: VoiceTicket, events: PlaybackEvents) {
        run(ticket, { events.finished(false) }) {
            val success = playback(ticket, events)
            if (active.compareAndSet(ticket, null)) events.finished(success)
        }
    }

    override fun cancel() {
        active.set(null)
        worker.queue.clear()
        synchronized(captureLock) {
            recording?.let { record -> runCatching { record.stop() } }
        }
        synchronized(playbackLock) {
            playing?.let { track ->
                runCatching { track.pause() }
                runCatching { track.flush() }
            }
        }
    }

    override fun close() {
        cancel()
        worker.execute {
            recognizer?.release()
            tts?.release()
            recognizer = null
            tts = null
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
                    Log.w("BesideVoice", "Native voice operation failed: ${failure.javaClass.simpleName}")
                    if (active.compareAndSet(owner, null)) onFailure()
                } catch (failure: LinkageError) {
                    Log.w("BesideVoice", "Native voice linkage failed: ${failure.javaClass.simpleName}")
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
                ), tokens = "$ASR/tokens.txt", numThreads = 1, modelType = "zipformer2",
            ),
            endpointConfig = EndpointConfig(EndpointRule(false, 3.5f, 0f),
                EndpointRule(true, .85f, 0f), EndpointRule(false, 0f, 9f)),
    )).also { recognizer = it }

    @SuppressLint("MissingPermission")
    private fun capture(turn: RecognitionTurn, events: RecognitionEvents): List<String> {
        val decoder = decoder()
        if (!alive(turn, turn.deadlineNs) || !hasPermission()) return emptyList()
        val minBytes = AudioRecord.getMinBufferSize(INPUT_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT)
        check(minBytes in 1..(INPUT_RATE * 2))
        val record = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, INPUT_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBytes, CHUNK * 8))
        val pcm = ShortArray(CHUNK)
        val samples = FloatArray(CHUNK)
        try {
            check(record.state == AudioRecord.STATE_INITIALIZED)
            val stream = decoder.createStream()
            try {
                synchronized(captureLock) {
                    if (!alive(turn, turn.deadlineNs) || !hasPermission()) return emptyList()
                    record.startRecording()
                    check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                    recording = record
                }
                var firstSampleNs = 0L
                var frames = 0
                var lastMeter = 0L
                var partial = ""
                events.listening()
                while (alive(turn, turn.deadlineNs) && hasPermission()) {
                    val size = record.read(pcm, 0, pcm.size, AudioRecord.READ_NON_BLOCKING)
                    check(size >= 0)
                    val at = SystemClock.elapsedRealtimeNanos()
                    // Reject an overrun rather than act on speech with a missing interval.
                    if (frames > 0 && at - firstSampleNs - frames * 1_000_000_000L / INPUT_RATE > 350_000_000L)
                        return emptyList()
                    if (size == 0) { Thread.sleep(8); continue }
                    if (frames == 0) firstSampleNs = at
                    frames += size
                    for (i in 0 until size) samples[i] = pcm[i] / 32768f
                    val segment = if (size == samples.size) samples else samples.copyOf(size)
                    stream.acceptWaveform(segment, INPUT_RATE)
                    while (alive(turn, turn.deadlineNs) && decoder.isReady(stream)) decoder.decode(stream)
                    val text = decoder.getResult(stream).text.trim().take(129)
                    if (text != partial) { partial = text; events.partial(text) }
                    if (at - lastMeter >= 100_000_000L) {
                        lastMeter = at
                        events.level(level(segment))
                    }
                    if (segment !== samples) segment.fill(0f)
                    if (decoder.isEndpoint(stream)) {
                        // A hard-length endpoint may cut a sentence in the middle. Treat it as incomplete.
                        if (frames >= INPUT_RATE * 9 || text.isBlank()) return emptyList()
                        events.processing()
                        return listOf(text)
                    }
                }
            } finally {
                stream.release()
            }
        } finally {
            pcm.fill(0)
            samples.fill(0f)
            synchronized(captureLock) {
                if (recording === record) recording = null
                try {
                    if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
                } finally { record.release() }
            }
        }
        return emptyList()
    }

    private fun playback(ticket: VoiceTicket, events: PlaybackEvents): Boolean {
        val synth = tts ?: newSynthesizer().also { tts = it }
        if (!alive(ticket, ticket.startByNs)) return false
        val sampleRate = synth.sampleRate()
        check(sampleRate == 24_000 && SPEAKER_ID < synth.numSpeakers())
        val minimum = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT)
        check(minimum in 1..sampleRate * 4)
        val track = AudioTrack.Builder().setAudioAttributes(speechAttributes)
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setSampleRate(sampleRate).build())
            .setBufferSizeInBytes(maxOf(minimum, sampleRate * 4 / 5))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        var submitted = 0
        var started = false
        var lastMeter = 0L
        fun current() = alive(ticket, ticket.finishByNs) && events.applicable()
        fun observeStart() {
            if (!started && current() && track.playbackHeadPosition > 0) {
                started = true
                events.started()
            }
        }
        try {
            check(track.state == AudioTrack.STATE_INITIALIZED)
            var committed = false
            var firstChunk = true
            val callback = NativeTtsCallback { chunk ->
                if (firstChunk) {
                    firstChunk = false
                    Log.i("BesideVoice", "Native TTS callback reached; start deadline valid=${alive(ticket, ticket.startByNs)}")
                }
                if (chunk.size > sampleRate * 15 - submitted || !current()) return@NativeTtsCallback 0
                if (chunk.isEmpty()) return@NativeTtsCallback 1
                if (!committed) {
                    if (!events.mayStart()) return@NativeTtsCallback 0
                    committed = true
                }
                var offset = 0
                while (offset < chunk.size && current()) {
                    val count = track.write(chunk, offset, minOf(480, chunk.size - offset), AudioTrack.WRITE_NON_BLOCKING)
                    if (count < 0) return@NativeTtsCallback 0
                    if (submitted == 0 && count > 0) synchronized(playbackLock) {
                        if (current()) { playing = track; track.play() }
                    }
                    offset += count
                    submitted += count
                    observeStart()
                    val now = SystemClock.elapsedRealtimeNanos()
                    if (started && count > 0 && now - lastMeter > 100_000_000L) {
                        lastMeter = now
                        events.level(level(chunk, offset - count, offset))
                    }
                    if (count == 0) Thread.sleep(8)
                }
                if (current()) 1 else 0
            }
            callback.requireCompatibleAbi()
            val generated = synth.generateWithCallback(ticket.message.speech, sid = SPEAKER_ID, callback = callback)
            if (callback.failed) Log.w("BesideVoice", "Native TTS callback failed; generation stopped")
            if (callback.failed || !current() || submitted == 0 || generated.samples.size != submitted) return false
            while (current()) {
                observeStart()
                if (started && track.playbackHeadPosition >= submitted) return true
                Thread.sleep(8)
            }
            return false
        } finally {
            synchronized(playbackLock) {
                if (playing === track) playing = null
                runCatching { track.pause() }
                runCatching { track.flush() }
                track.release()
            }
        }
    }

    private fun newSynthesizer() =
        OfflineTts(context.assets, OfflineTtsConfig(
            model = OfflineTtsModelConfig(kokoro = OfflineTtsKokoroModelConfig(
                model = "$TTS/model.int8.onnx", voices = "$TTS/voices.bin", tokens = "$TTS/tokens.txt",
                lexicon = "$TTS/lexicon-us-en.txt,$TTS/lexicon-zh.txt",
            ), numThreads = 2),
            maxNumSentences = 1,
        ))
}

private fun level(samples: FloatArray, from: Int = 0, end: Int = samples.size): Float {
    var energy = 0f
    for (index in from until end) energy += samples[index] * samples[index]
    return (sqrt(energy / (end - from).coerceAtLeast(1)) * 4).coerceIn(0f, 1f)
}
