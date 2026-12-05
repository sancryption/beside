package com.beside.android

import android.Manifest
import android.content.Intent
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil

/** Uses the actual choreographer clock while the ordinary main screen and CameraX are active. */
class HandsetIrisWorkloadTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation

    @Test fun activeCameraAndInferenceWindowTiming() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("handsetPerception") == "true")
        val context = instrumentation.targetContext
        automation.grantRuntimePermission(context.packageName, Manifest.permission.CAMERA)
        context.startActivity(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        waitFor("Start", byDescription = true, click = true)
        waitFor("Camera", byDescription = true, click = true)
        waitFor("Allow local camera", click = true)
        waitFor("CAMERA ACTIVE")
        var activity: MainActivity? = null
        instrumentation.runOnMainSync {
            activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().single()
        }
        val window = checkNotNull(activity).window
        val collector = HandlerThread("perception-frame-metrics").apply { start() }
        val measurements = Collections.synchronizedList(mutableListOf<Long>())
        val missedCallbacks = AtomicInteger()
        val listener = Window.OnFrameMetricsAvailableListener { _, frame, missed ->
            val duration = frame.getMetric(FrameMetrics.TOTAL_DURATION)
            if (duration > 0) measurements.add(duration)
            missedCallbacks.addAndGet(missed)
        }
        val memory = Debug.MemoryInfo()
        try {
            SystemClock.sleep(2_000) // Warm camera and model before the fixed window.
            instrumentation.runOnMainSync {
                window.addOnFrameMetricsAvailableListener(listener, Handler(collector.looper))
            }
            SystemClock.sleep(6_000)
            Debug.getMemoryInfo(memory)
        } finally {
            instrumentation.runOnMainSync {
                window.removeOnFrameMetricsAvailableListener(listener)
                activity?.finish()
            }
            collector.quitSafely()
            collector.join(2_000)
        }
        val values = synchronized(measurements) { measurements.sorted() }
        assertTrue("Expected real frames with an active camera", values.size >= 10)
        println("HANDSET_IRIS active_window_ms=6000 samples=${values.size} p50_ns=${values[(values.size - 1) / 2]}" +
            " p95_ns=${values[ceil(.95 * values.size).toInt() - 1]} over_16_67_ms=${values.count { it > 16_670_000 }}" +
            " missing_metric_callbacks=${missedCallbacks.get()} process_pss_kib=${memory.totalPss}")
    }

    private fun waitFor(label: String, byDescription: Boolean = false, click: Boolean = false) {
        fun find(node: AccessibilityNodeInfo?): Boolean {
            node ?: return false
            val text = if (byDescription) node.contentDescription else node.text
            if (text?.toString() == label && (!click || node.performAction(AccessibilityNodeInfo.ACTION_CLICK))) return true
            for (index in 0 until node.childCount) if (find(node.getChild(index))) return true
            return false
        }
        val deadline = SystemClock.elapsedRealtime() + 15_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (find(automation.rootInActiveWindow)) return
            SystemClock.sleep(100)
        }
        throw AssertionError("Controls did not reach $label")
    }
}
