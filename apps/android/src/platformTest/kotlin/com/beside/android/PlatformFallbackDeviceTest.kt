package com.beside.android

import android.os.SystemClock
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.beside.android.audio.PlatformVoice
import com.beside.android.audio.RecognitionEvents
import com.beside.core.safety.SessionBoundary
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class PlatformFallbackDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun unavailableOnDeviceRecognitionOpensRealGeneralProvider() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("voiceHardware") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val boundary = SessionBoundary(SystemClock::elapsedRealtimeNanos, namespace = "general-provider-test")
        val engine = PlatformVoice(compose.activity) { false }
        val signaled = CountDownLatch(1)
        val opened = AtomicBoolean(false)
        boundary.foreground(true)
        val token = requireNotNull(boundary.start().token)
        assertTrue(boundary.consentToVoice(token))
        val turn = requireNotNull(boundary.beginRecognition(token, engine.model))
        try {
            instrumentation.runOnMainSync {
                engine.listen(turn, object : RecognitionEvents {
                    override fun listening() { opened.set(true); signaled.countDown() }
                    override fun level(value: Float) = Unit
                    override fun partial(text: String) = Unit
                    override fun processing() = Unit
                    override fun result(alternatives: List<String>) { signaled.countDown() }
                    override fun failed(unavailable: Boolean) { signaled.countDown() }
                })
            }
            assertTrue("General provider opened before deadline", signaled.await(12, TimeUnit.SECONDS))
            assertTrue("Missing on-device provider must not prevent listening", opened.get())
            println("VOICE_DEVICE forced_on_device_unavailable=true general_provider_opened=true")
        } finally {
            instrumentation.runOnMainSync { engine.close() }
            boundary.endRecognition(turn)
            boundary.stop()
        }
    }
}
