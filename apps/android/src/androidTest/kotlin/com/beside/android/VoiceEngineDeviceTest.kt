package com.beside.android

import android.os.SystemClock
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.beside.android.audio.*
import com.beside.core.safety.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Opt-in real handset audio smoke; no recorded media or transcript is retained. */
class VoiceEngineDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun realEnginePlaysAuthorizedCommandFeedback() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("voiceHardware") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val engine = createVoiceEngine(compose.activity)
        val ready = CountDownLatch(1)
        val available = AtomicBoolean(false)
        val done = CountDownLatch(1)
        val completed = AtomicBoolean(false)
        val started = AtomicBoolean(false)
        val boundary = SessionBoundary(SystemClock::elapsedRealtimeNanos, namespace = "voice-device-test")
        try {
            instrumentation.runOnMainSync { engine.prepare { available.set(it); ready.countDown() } }
            assertTrue("Model initialization deadline", ready.await(30, TimeUnit.SECONDS))
            assertTrue("Voice engine available", available.get())
            boundary.foreground(true)
            val token = requireNotNull(boundary.start().token)
            assertTrue(boundary.consentToVoice(token))
            val turn = requireNotNull(boundary.beginRecognition(token, engine.model))
            val ticket = requireNotNull(boundary.receiveTranscript(
                TranscriptCandidate(turn, SystemClock.elapsedRealtimeNanos(), listOf("repeat"), true)))
            boundary.endRecognition(turn)
            assertTrue(boundary.acceptVoice(ticket))
            instrumentation.runOnMainSync {
                engine.speak(ticket, object : PlaybackEvents {
                    override fun mayStart() = boundary.commitVoiceStart(ticket)
                    override fun applicable() = boundary.ownsVoice(ticket)
                    override fun level(value: Float) = Unit
                    override fun started() { started.set(boundary.acknowledgeVoice(ticket, VoiceDelivery.STARTED)) }
                    override fun finished(success: Boolean) {
                        completed.set(success && boundary.acknowledgeVoice(ticket, VoiceDelivery.COMPLETED))
                        done.countDown()
                    }
                })
            }
            assertTrue("Playback deadline", done.await(21, TimeUnit.SECONDS))
            assertTrue("Audio playback started", started.get())
            assertTrue("Audio playback completed", completed.get())
            println("VOICE_DEVICE playback_completed=true engine=${engine.model}")
        } finally {
            instrumentation.runOnMainSync { engine.close() }
            boundary.stop()
        }
    }

    @Test fun concreteCallbackAbiSurvivesDexAndContainsErrors() {
        val callback = NativeTtsCallback { throw IllegalStateException("callback fixture") }
        callback.requireCompatibleAbi()
        assertEquals(0, callback(floatArrayOf(0f)))
        assertTrue(callback.failed)
    }

    @Test fun realEngineOpensMicrophoneAndCancels() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("voiceHardware") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val engine = createVoiceEngine(compose.activity)
        val ready = CountDownLatch(1)
        val available = AtomicBoolean(false)
        val listening = CountDownLatch(1)
        val opened = AtomicBoolean(false)
        val callbacks = java.util.concurrent.atomic.AtomicInteger()
        val boundary = SessionBoundary(SystemClock::elapsedRealtimeNanos, namespace = "voice-input-device-test")
        try {
            instrumentation.runOnMainSync { engine.prepare { available.set(it); ready.countDown() } }
            assertTrue(ready.await(30, TimeUnit.SECONDS))
            assertTrue(available.get())
            boundary.foreground(true)
            val token = requireNotNull(boundary.start().token)
            assertTrue(boundary.consentToVoice(token))
            val turn = requireNotNull(boundary.beginRecognition(token, engine.model))
            instrumentation.runOnMainSync {
                engine.listen(turn, object : RecognitionEvents {
                    override fun listening() { callbacks.incrementAndGet(); opened.set(true); listening.countDown() }
                    override fun level(value: Float) { callbacks.incrementAndGet() }
                    override fun partial(text: String) { callbacks.incrementAndGet() }
                    override fun processing() { callbacks.incrementAndGet() }
                    override fun result(alternatives: List<String>) { callbacks.incrementAndGet(); listening.countDown() }
                    override fun failed(unavailable: Boolean) { callbacks.incrementAndGet(); listening.countDown() }
                })
            }
            assertTrue("Microphone opens before turn deadline", listening.await(12, TimeUnit.SECONDS))
            assertTrue("Recognizer reported listening", opened.get())
            instrumentation.runOnMainSync { engine.cancel() }
            boundary.endRecognition(turn)
            // Flush queued main-thread service callbacks after cancellation.
            instrumentation.waitForIdleSync()
            println("VOICE_DEVICE microphone_opened=true cancelled=true engine=${engine.model}")
        } finally {
            instrumentation.runOnMainSync { engine.close() }
            boundary.stop()
        }
    }
}
