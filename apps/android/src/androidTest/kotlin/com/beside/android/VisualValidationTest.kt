package com.beside.android

import android.graphics.Bitmap
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.Collections

/** Actual app/window capture on an emulator; never camera media or recognized-text logging. */
class VisualValidationTest {
    @Test fun captureActualMainScreenAndMeasureWindowFrames() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val timings=Collections.synchronizedList(mutableListOf<Long>())
        val listener=Window.OnFrameMetricsAvailableListener { _,metrics,_ ->
            timings.add(metrics.getMetric(FrameMetrics.TOTAL_DURATION))
        }
        // startActivitySync waits for an empty main queue; a real continuously animated window
        // need not become idle. Start asynchronously and observe the real resumed lifecycle.
        instrumentation.targetContext.startActivity(Intent(instrumentation.targetContext,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        var activity:MainActivity?=null
        val deadline=SystemClock.elapsedRealtime()+15000
        while(activity==null && SystemClock.elapsedRealtime()<deadline) {
            instrumentation.runOnMainSync {
                activity=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().firstOrNull()
            }
            if(activity==null) SystemClock.sleep(50)
        }
        val window=checkNotNull(activity).window
        try {
            instrumentation.runOnMainSync { window.addOnFrameMetricsAvailableListener(listener,Handler(Looper.getMainLooper())) }
            SystemClock.sleep(6000)
            val bitmap=instrumentation.uiAutomation.takeScreenshot()
            assertNotNull(bitmap)
            val directory=File(instrumentation.targetContext.getExternalFilesDir(null),"ui-validation").apply { mkdirs() }
            File(directory,"main-screen.png").outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
            bitmap.recycle()
        } finally {
            instrumentation.runOnMainSync { window.removeOnFrameMetricsAvailableListener(listener);activity?.finish() }
        }
        val sorted=synchronized(timings) { timings.drop(20).filter { it>0 }.sorted() }
        println("UI_FRAME_COUNT captured=${timings.size} measured=${sorted.size}")
        assertTrue("Expected real animated window frames",sorted.size>=30)
        println("UI_FRAMES samples=${sorted.size} warmup_dropped=20 total_p50_ns=${sorted[(sorted.size-1)/2]} total_p95_ns=${sorted[((sorted.size*.95).toInt()).coerceAtMost(sorted.lastIndex)]} over_16_67_ms=${sorted.count { it>16670000 }} emulator_only=true")
    }
}
