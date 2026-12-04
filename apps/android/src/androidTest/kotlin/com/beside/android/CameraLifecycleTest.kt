package com.beside.android

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.beside.android.camera.SessionCamera
import com.beside.core.safety.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Requires a real/emulated back camera. Consumes metadata/scalar quality only; never saves media. */
class CameraLifecycleTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun realAcquisitionStopsAndCannotAdmitLateFrames() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(Build.VERSION.SDK_INT >= 28)
        assumeTrue(compose.activity.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA))
        instrumentation.uiAutomation.grantRuntimePermission(compose.activity.packageName, Manifest.permission.CAMERA)
        val boundary = SessionBoundary(SystemClock::elapsedRealtimeNanos)
        val seen = CountDownLatch(1)
        var camera: SessionCamera? = null
        lateinit var token: CaptureToken
        try {
            compose.runOnUiThread {
                boundary.foreground(true); boundary.start(); boundary.permissions(true); boundary.enableCamera(true)
                token = boundary.snapshot().token!!
                camera = SessionCamera(compose.activity, compose.activity, boundary) {
                    if (boundary.snapshot().cameraConfirmed && camera?.qualityDiagnostic != null) seen.countDown()
                }
                camera!!.start(token)
            }
            assertTrue("No real CameraX analysis frame within test timeout", seen.await(15, TimeUnit.SECONDS))
            compose.runOnUiThread {
                assertNotNull(camera!!.diagnostic)
                assertTrue(camera!!.diagnostic!!.width > 0)
                assertTrue(camera!!.diagnostic!!.captureTimestampNs > 0)
                val quality = camera!!.qualityDiagnostic!!
                assertEquals(token, quality.token)
                assertEquals(com.beside.core.quality.QualityKnowledge.UNKNOWN, quality.assessment.evidenceSufficiency)
                assertTrue(quality.evaluationDurationNs >= 0)
                assertNotNull("Real YUV camera should supply valid luma metrics", quality.assessment.metrics)
                assertTrue(quality.assessment.metrics!!.sampleCount <= 4096)
                boundary.stop(); camera!!.stop()
                assertFalse(boundary.frameArrived(token))
                assertNull(camera!!.diagnostic)
                assertNull(camera!!.qualityDiagnostic)
            }
        } finally {
            compose.runOnUiThread { boundary.stop(); camera?.stop() }
        }
    }

    @Test fun pendingProviderCannotReviveStoppedSession() {
        val boundary = SessionBoundary(SystemClock::elapsedRealtimeNanos)
        compose.runOnUiThread {
            boundary.foreground(true); boundary.start(); boundary.permissions(true); boundary.enableCamera(true)
            val token = boundary.snapshot().token!!
            val camera = SessionCamera(compose.activity, compose.activity, boundary) { }
            camera.start(token)
            boundary.stop(); camera.stop()
            assertFalse(boundary.admits(token))
            assertNull(camera.diagnostic)
            assertNull(camera.qualityDiagnostic)
            assertEquals(CaptureState.INACTIVE, boundary.snapshot().state)
        }
    }
}
