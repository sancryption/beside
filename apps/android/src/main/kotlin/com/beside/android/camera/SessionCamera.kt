package com.beside.android.camera

import android.content.Context
import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.CameraInfo
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.beside.core.contracts.FrameOwner
import com.beside.core.safety.CaptureToken
import com.beside.core.safety.SessionBoundary
import com.beside.core.safety.DevelopmentCapturePolicy

data class CaptureDiagnostic(
    val observationId: String,
    val observationSequence: Long,
    val captureTimestampNs: Long,
    val receivedElapsedNs: Long,
    val width: Int,
    val height: Int,
)

/** Main-executor metadata consumer only. No inference, copying, persistence or async readers. */
class SessionCamera(
    private val context: Context,
    private val owner: LifecycleOwner,
    private val boundary: SessionBoundary,
    private val policy: DevelopmentCapturePolicy = DevelopmentCapturePolicy(),
    private val changed: () -> Unit,
) {
    private val executor = ContextCompat.getMainExecutor(context)
    private val handler = Handler(Looper.getMainLooper())
    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private var preview: Preview? = null
    private var cameraInfo: CameraInfo? = null
    private var active: CaptureToken? = null
    private var sequence = 0L
    var diagnostic: CaptureDiagnostic? = null
        private set

    fun start(token: CaptureToken) {
        stop()
        if (!boundary.admits(token)) return
        active = token
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            // A provider future cannot revive a stopped, paused or superseded session.
            if (active != token || !boundary.admits(token)) return@addListener
            try {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    boundary.permissions(false)
                    stop(); changed()
                    return@addListener
                }
                val cameraProvider = future.get()
                provider = cameraProvider
                val useCase = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis = useCase
                useCase.setAnalyzer(executor) { image ->
                    val frame = FrameOwner(SystemClock::elapsedRealtimeNanos,
                        SystemClock.elapsedRealtimeNanos() + policy.maxFrameLeaseNs) { image.close() }
                    try {
                        frame.read {
                            boundary.permissions(ContextCompat.checkSelfPermission(context,
                                Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
                            if (active == token && boundary.frameArrived(token)) {
                                sequence = Math.addExact(sequence, 1)
                                diagnostic = CaptureDiagnostic(
                                    "${token.processNamespace}:${token.session}:$sequence",
                                    sequence, image.imageInfo.timestamp,
                                    SystemClock.elapsedRealtimeNanos(), image.width, image.height,
                                )
                            }
                        }
                    } catch (_: Exception) {
                        boundary.fail(token)
                    } finally {
                        try { frame.drain() } catch (_: Exception) { boundary.fail(token, cleanup = true) }
                        if (!boundary.admits(token)) stop()
                        changed()
                    }
                }
                val camera = cameraProvider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, useCase)
                cameraInfo = camera.cameraInfo
                camera.cameraInfo.cameraState.observe(owner) { state ->
                    if (active == token && state.error != null) {
                        boundary.fail(token)
                        stop()
                        changed()
                    }
                }
            } catch (_: Exception) {
                boundary.fail(token)
                stop()
                changed()
            }
        }, executor)
    }

    fun showPreview(view: PreviewView?) {
        val token = active ?: return
        try {
            preview?.let { provider?.unbind(it) }
            preview = null
            if (view == null || !boundary.admits(token)) return
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                boundary.permissions(false)
                stop(); changed()
                return
            }
            val useCase = Preview.Builder().build()
            useCase.setSurfaceProvider(view.surfaceProvider)
            provider?.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, useCase)
            preview = useCase
        } catch (_: Exception) {
            boundary.cleanupFailed()
            stop()
            changed()
        }
    }

    fun stop() {
        val old = active
        active = null
        handler.removeCallbacksAndMessages(null)
        try {
            cameraInfo?.cameraState?.removeObservers(owner)
            try { analysis?.clearAnalyzer() } finally {
                val useCases = listOfNotNull(analysis, preview).toTypedArray()
                if (useCases.isNotEmpty()) provider?.unbind(*useCases)
            }
        } catch (_: Exception) {
            if (old != null) boundary.cleanupFailed()
        } finally {
            analysis = null
            preview = null
            cameraInfo = null
            diagnostic = null
        }
    }

    fun scheduleExpiry(token: CaptureToken, delayMs: Long) {
        handler.postDelayed({
            if (active == token && !boundary.admits(token)) {
                stop()
                changed()
            }
        }, delayMs)
    }
}
