package com.beside.android

import android.Manifest
import android.content.Intent
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.beside.android.camera.SessionCamera
import com.beside.core.safety.SessionBoundary
import com.beside.core.tracking.TrackingResult
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil

/** Uses the actual choreographer clock, with the idle iris and independent real CameraX workload. */
class HandsetIrisWorkloadTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun activeCameraAndInferenceWindowTiming() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("handsetPerception") == "true")
        val context = instrumentation.targetContext
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.CAMERA)
        context.startActivity(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        var activity: MainActivity? = null
        await("MainActivity resumed", 15_000) {
            instrumentation.runOnMainSync {
                activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().firstOrNull()
            }
            activity != null
        }
        val screen = checkNotNull(activity)
        val boundary = SessionBoundary(SystemClock::elapsedRealtimeNanos)
        lateinit var camera: SessionCamera
        instrumentation.runOnMainSync {
            boundary.foreground(true)
            boundary.start()
            boundary.permissions(true)
            camera = SessionCamera(screen, screen, boundary) {}
            camera.start(boundary.enableCamera(true).token!!)
        }
        val window = screen.window
        val collector = HandlerThread("perception-frame-metrics").apply { start() }
        val measurements = Collections.synchronizedList(mutableListOf<Long>())
        val missedCallbacks = AtomicInteger()
        val listener = Window.OnFrameMetricsAvailableListener { _, frame, missed ->
            val duration = frame.getMetric(FrameMetrics.TOTAL_DURATION)
            if (duration > 0) measurements.add(duration)
            missedCallbacks.addAndGet(missed)
        }
        val memory = Debug.MemoryInfo()
        var detectorCompletions: Long
        try {
            await("CameraX detector and tracker warmed", 30_000) {
                camera.perception?.latest?.tracking is TrackingResult.Candidates
            }
            val before = camera.perception!!.completed
            instrumentation.runOnMainSync {
                window.addOnFrameMetricsAvailableListener(listener, Handler(collector.looper))
            }
            SystemClock.sleep(6_000)
            detectorCompletions = camera.perception!!.completed - before
            Debug.getMemoryInfo(memory)
        } finally {
            instrumentation.runOnMainSync {
                window.removeOnFrameMetricsAvailableListener(listener)
                boundary.stop()
                camera.stop()
                screen.finish()
            }
            collector.quitSafely()
            collector.join(2_000)
        }
        val values = synchronized(measurements) { measurements.sorted() }
        assertTrue("Expected real frames with an active camera", values.size >= 10)
        assertTrue("Expected detector completions during the window", detectorCompletions > 0)
        println("HANDSET_IRIS iris_state=idle active_window_ms=6000 detector_updates=$detectorCompletions" +
            " samples=${values.size} p50_ns=${values[(values.size - 1) / 2]}" +
            " p95_ns=${values[ceil(.95 * values.size).toInt() - 1]} over_16_67_ms=${values.count { it > 16_670_000 }}" +
            " missing_metric_callbacks=${missedCallbacks.get()} process_pss_kib=${memory.totalPss}")
    }

    private fun await(description: String, timeoutMs: Long, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        throw AssertionError("Timed out waiting for $description")
    }
}
