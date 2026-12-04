package com.beside.android.camera

import android.content.Context
import android.graphics.ImageFormat
import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.CameraInfo
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.beside.core.contracts.FrameOwner
import com.beside.core.safety.CaptureToken
import com.beside.core.safety.SessionBoundary
import com.beside.core.safety.DevelopmentCapturePolicy
import com.beside.core.quality.*

data class CaptureDiagnostic(
    val observationId: String,
    val observationSequence: Long,
    val captureTimestampNs: Long,
    val receivedElapsedNs: Long,
    val width: Int,
    val height: Int,
)

data class CaptureQualityDiagnostic(
    val observationId: String,
    val token: CaptureToken,
    val receivedElapsedNs: Long,
    val evaluatedElapsedNs: Long,
    val evaluationDurationNs: Long,
    val assessment: CaptureQualityAssessment,
)

/** One bounded synchronous reader. Only metadata and scalar quality candidates leave the callback. */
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
    private val quality = CaptureQualityEvaluator()
    private val cadence = QualitySampleCadence(quality.policy.sampleIntervalNs)
    var diagnostic: CaptureDiagnostic? = null
        private set
    var qualityDiagnostic: CaptureQualityDiagnostic? = null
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
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .build()
                analysis = useCase
                useCase.setAnalyzer(executor) { image ->
                    val frame = FrameOwner(SystemClock::elapsedRealtimeNanos,
                        SystemClock.elapsedRealtimeNanos() + policy.maxFrameLeaseNs) { image.close() }
                    var candidate: CaptureQualityDiagnostic? = null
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
                                val received = diagnostic!!.receivedElapsedNs
                                if (cadence.claim(received)) {
                                    val started = SystemClock.elapsedRealtimeNanos()
                                    val assessment = assess(image)
                                    val finished = SystemClock.elapsedRealtimeNanos()
                                    candidate = CaptureQualityDiagnostic(diagnostic!!.observationId, token,
                                        received, finished, finished - started, assessment)
                                }
                            }
                        }
                    } catch (_: Exception) {
                        boundary.fail(token)
                    } finally {
                        try { frame.drain() } catch (_: Exception) { boundary.fail(token, cleanup = true) }
                        // Publish only after reader deadline and release checks succeed. Stop revokes candidates.
                        if (active == token && boundary.admits(token)) candidate?.let { qualityDiagnostic = it }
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

    private fun assess(image: ImageProxy): CaptureQualityAssessment {
        if (image.format != ImageFormat.YUV_420_888) return quality.unavailable(QualityFinding.UNSUPPORTED_FORMAT)
        return try {
            val crop = image.cropRect
            val y = image.planes.firstOrNull() ?: return quality.unavailable(QualityFinding.INVALID_LUMA)
            quality.evaluate(LumaPlane.cropped(y.buffer, image.width, image.height,
                crop.left, crop.top, crop.right, crop.bottom, y.rowStride, y.pixelStride))
        } catch (_: IllegalArgumentException) {
            quality.unavailable(QualityFinding.INVALID_LUMA)
        }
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
            qualityDiagnostic = null
            cadence.reset()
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
