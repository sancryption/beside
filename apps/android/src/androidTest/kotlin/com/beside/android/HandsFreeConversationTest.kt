package com.beside.android

import android.Manifest
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.beside.android.audio.PlaybackEvents
import com.beside.android.audio.RecognitionEvents
import com.beside.android.audio.VoiceController
import com.beside.android.audio.VoiceEngine
import com.beside.android.audio.VoiceState
import com.beside.android.audio.WakeResult
import com.beside.core.safety.CaptureState
import com.beside.core.safety.RecognitionTurn
import com.beside.core.safety.SessionBoundary
import com.beside.core.safety.VoiceDelivery
import com.beside.core.safety.VoiceTicket
import org.junit.Assert.*
import java.util.concurrent.atomic.AtomicReference
import org.junit.Test

class HandsFreeConversationTest {
    @Test fun wakeFollowupAndInterruptionUseSeparateAudioWindows() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(
            instrumentation.targetContext.packageName, Manifest.permission.RECORD_AUDIO)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            checkConversation(scenario)
        }
    }

    private fun checkConversation(scenario: ActivityScenario<MainActivity>) {
        val boundary = SessionBoundary(SystemClock::elapsedRealtimeNanos)
        val engine = ConversationAudio()
        val state = AtomicReference(VoiceState.IDLE)
        lateinit var controller: VoiceController
        scenario.onActivity {
            boundary.foreground(true)
            val token = requireNotNull(boundary.start().token)
            controller = VoiceController(it, boundary, { new, _ -> state.set(new) }, {},
                engine = engine)
            assertTrue(controller.consent(token, handsFree = true))
            controller.startHandsFree(token)
        }
        try {
            scenario.onActivity {
                assertEquals(VoiceState.WAKE_READY, state.get())
                assertFalse(engine.duplex)
                requireNotNull(engine.wake)(WakeResult.DETECTED)
                requireNotNull(engine.input).result(listOf("what can I say"))
                val reply = requireNotNull(engine.output)
                assertTrue(reply.mayStart())
                reply.started()
                assertTrue(engine.duplex)
                assertNull(engine.input)
                reply.finished(true)
                assertNull(engine.input)
            }
            awaitState(state, VoiceState.LISTENING)
            scenario.onActivity { requireNotNull(engine.input).result(emptyList()) }
            awaitState(state, VoiceState.WAKE_READY)
            scenario.onActivity {
                requireNotNull(engine.wake)(WakeResult.DETECTED)
                requireNotNull(engine.input).result(listOf("repeat that"))
                val reply = requireNotNull(engine.output)
                assertTrue(reply.mayStart())
                reply.started()
                requireNotNull(engine.wake)(WakeResult.DETECTED)
                assertEquals(VoiceDelivery.INTERRUPTED, boundary.voiceDelivery())
                assertNull(engine.input)
                reply.finished(true)
                assertEquals(VoiceDelivery.INTERRUPTED, boundary.voiceDelivery())
            }
            awaitState(state, VoiceState.LISTENING)
            scenario.onActivity {
                requireNotNull(engine.input).result(listOf("repeat that"))
                val reply = requireNotNull(engine.output)
                assertTrue(reply.mayStart())
                reply.started()
                boundary.interruptVoice()
                controller.reconcile(boundary.snapshot().token)
                assertNull(engine.wake)
                assertNull(engine.input)
            }
            awaitState(state, VoiceState.WAKE_READY)
            scenario.onActivity {
                requireNotNull(engine.wake)(WakeResult.DETECTED)
                requireNotNull(engine.input).result(listOf("pause the session"))
            }
            awaitState(state, VoiceState.PAUSED_WAKE)
            scenario.onActivity {
                requireNotNull(engine.wake)(WakeResult.DETECTED)
                requireNotNull(engine.input).result(listOf("resume the session"))
            }
            awaitState(state, VoiceState.WAKE_READY)
            scenario.onActivity {
                requireNotNull(engine.wake)(WakeResult.DETECTED)
                requireNotNull(engine.input).result(listOf("stop"))
                assertEquals(CaptureState.INACTIVE, boundary.snapshot().state)
                assertNull(engine.wake)
            }
        } finally {
            scenario.onActivity { controller.close() }
        }
    }
    private fun awaitState(state: AtomicReference<VoiceState>, expected: VoiceState) {
        val deadline = SystemClock.elapsedRealtime() + 2_000
        while (state.get() != expected && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(20)
        assertEquals(expected, state.get())
    }
}

private class ConversationAudio : VoiceEngine {
    override val model = "conversation fixture"
    override val supportsHandsFree = true
    var duplex = false
    var wake: ((WakeResult) -> Unit)? = null
    var input: RecognitionEvents? = null
    var output: PlaybackEvents? = null

    override fun watchWakeWord(deadlineNs: Long, duringPlayback: Boolean, ready: () -> Unit,
        finished: (WakeResult) -> Unit) {
        duplex = duringPlayback
        wake = { result -> wake = null; finished(result) }
        ready()
    }

    override fun listen(turn: RecognitionTurn, events: RecognitionEvents) {
        input = events
        events.listening()
    }

    override fun speak(ticket: VoiceTicket, events: PlaybackEvents) {
        input = null
        output = events
    }

    override fun cancel() {
        wake = null
        input = null
        output = null
    }

    override fun close() = cancel()
}
