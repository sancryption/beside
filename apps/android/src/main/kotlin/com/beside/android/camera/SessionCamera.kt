package com.beside.android.camera

import android.content.Context
import android.graphics.ImageFormat
import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.CameraInfo
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.beside.core.contracts.FrameOwner
import com.beside.core.safety.CaptureToken
import com.beside.core.safety.SessionBoundary
import com.beside.core.safety.DevelopmentCapturePolicy
import com.beside.core.safety.VisualRequest
import com.beside.core.quality.*
import com.beside.core.ocr.PixelRegion
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class CaptureDiagnostic(
    val observationId: String,
    val observationSequence: Long,
    val captureTimestampNs: Long,
    val receivedElapsedNs: Long,
    val width: Int,
    val height: Int,
    val crop: PixelRegion,
    val rotationDegrees: Int,
    val receivedUtc: Instant,
)

data class CaptureQualityDiagnostic(
    val observationId: String,
    val token: CaptureToken,
    val receivedElapsedNs: Long,
    val evaluatedElapsedNs: Long,
    val evaluationDurationNs: Long,
    val assessment: CaptureQualityAssessment,
    val capture: CaptureDiagnostic,
)

/** CameraX owns the image until the analyzer releases its lease. Perception then owns the bounded copy. */
class SessionCamera(
    private val context: Context,
    private val owner: LifecycleOwner,
    private val boundary: SessionBoundary,
    private val policy: DevelopmentCapturePolicy = DevelopmentCapturePolicy(),
    private val visualDemandOnly: Boolean = false,
    private val changed: () -> Unit,
) {
    private val executor = ContextCompat.getMainExecutor(context)
    private val handler = Handler(Looper.getMainLooper())
    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private var preview: Preview? = null
    private var cameraInfo: CameraInfo? = null
    @Volatile private var active: CaptureToken? = null
    private val quality = CaptureQualityEvaluator()
    private data class Publication(val token: CaptureToken, val frame: CaptureDiagnostic,
        val quality: CaptureQualityDiagnostic?, val qualitySamples: Long, val firstReceivedNs: Long)
    private val pending = AtomicReference<Publication?>()
    private val publicationScheduled = AtomicBoolean()
    private val lifecycleHandler = Handler(Looper.getMainLooper())
    internal var selectedModel: DetectorModel = if (com.beside.android.BuildConfig.USE_YOLOE)
        DetectorModel.YOLOE else DetectorModel.YOLOX
    @Volatile internal var diagnosticsActive = false
    @Volatile internal var perception: HandsetPerception? = null
        private set
    var qualitySamples = 0L
        private set
    var firstReceivedNs = 0L
        private set
    var diagnostic: CaptureDiagnostic? = null
        private set
    var qualityDiagnostic: CaptureQualityDiagnostic? = null
        private set

    fun start(token: CaptureToken) {
        stop()
        if (!boundary.admits(token)) return
        active = token
        val pipeline = HandsetPerception(context, token, selectedModel, boundary,
            { !visualDemandOnly || diagnosticsActive }) { expected ->
            active == expected && hasPermission() && boundary.admits(expected)
        }
        perception = pipeline
        pipeline.start()
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            // A provider future cannot revive a stopped, paused or superseded session.
            if (active != token || !boundary.admits(token)) return@addListener
            try {
                if (!hasPermission()) {
                    boundary.permissions(false)
                    stop(); changed()
                    return@addListener
                }
                val cameraProvider = future.get()
                provider = cameraProvider
                val useCase = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(
                        ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
                    ).build())
                    .build()
                analysis = useCase
                val cadence = QualitySampleCadence(quality.policy.sampleIntervalNs)
                var sequence = 0L
                var samples = 0L
                var firstReceived = 0L
                val stopping = AtomicBoolean()
                useCase.setAnalyzer(analyzer) { image ->
                    val received = SystemClock.elapsedRealtimeNanos()
                    val frame = FrameOwner(SystemClock::elapsedRealtimeNanos, received + policy.maxFrameLeaseNs) { image.close() }
                    var publication: Publication? = null
                    var perceptionDispatch: ((Boolean) -> Unit)? = null
                    var readSucceeded = false
                    try {
                        frame.read {
                            if (active != token) return@read
                            if (!hasPermission()) {
                                boundary.permissions(false)
                                return@read
                            }
                            if (active == token && boundary.frameArrived(token)) {
                                sequence = Math.addExact(sequence, 1)
                                if (sequence == 1L) firstReceived = received
                                if (cadence.claim(received)) {
                                    val rect = image.cropRect
                                    val observation = CaptureDiagnostic(
                                        "${token.processNamespace}:${token.session}:${token.generation}:$sequence",
                                        sequence, image.imageInfo.timestamp, received, image.width, image.height,
                                        PixelRegion(rect.left, rect.top, rect.right, rect.bottom),
                                        image.imageInfo.rotationDegrees, Instant.now(),
                                    )
                                    val started = SystemClock.elapsedRealtimeNanos()
                                    val assessment = assess(image)
                                    val finished = SystemClock.elapsedRealtimeNanos()
                                    val candidate = CaptureQualityDiagnostic(observation.observationId, token,
                                        received, finished, finished - started, assessment, observation)
                                    publication = Publication(token, observation, candidate, ++samples, firstReceived)
                                    perceptionDispatch = pipeline.copy(image, candidate)
                                }
                            }
                        }
                        readSucceeded = true
                    } catch (_: Exception) {
                        // A slow copy has already lost admission. Drop it and keep latest-frame capture live.
                        if (SystemClock.elapsedRealtimeNanos() < received + policy.maxFrameLeaseNs) boundary.fail(token)
                    } finally {
                        try { frame.drain() } catch (_: Exception) {
                            readSucceeded = false
                            boundary.fail(token, cleanup = true)
                        }
                        val current = active == token && boundary.admits(token)
                        perceptionDispatch?.invoke(readSucceeded && current)
                        if (current && readSucceeded) publication?.let(::publish)
                        if (active == token && !current && stopping.compareAndSet(false, true)) executor.execute {
                            if (active == token && !boundary.admits(token)) { stop(); changed() }
                        }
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

    private fun publish(value: Publication) {
        pending.set(value)
        schedulePublication()
    }

    private fun schedulePublication() {
        if (!publicationScheduled.compareAndSet(false, true)) return
        lifecycleHandler.post {
            val value = pending.getAndSet(null)
            if (value != null && active == value.token && boundary.admits(value.token) && hasPermission()) {
                diagnostic = value.frame
                qualityDiagnostic = value.quality
                qualitySamples = value.qualitySamples
                firstReceivedNs = value.firstReceivedNs
                changed()
            }
            publicationScheduled.set(false)
            if (pending.get() != null) schedulePublication()
        }
    }

    private fun hasPermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    internal fun worldSnapshot() = boundary.worldSnapshot()
    internal fun goalDiagnostics() = boundary.goalDiagnostics()
    internal fun taskDiagnostics() = boundary.taskDiagnostics()
    internal fun verificationDiagnostics() = boundary.verificationDiagnostics()
    internal fun interventionDiagnostics() = boundary.interventionDiagnostics()
    internal fun goalPredecessor() = boundary.goalPredecessor()
    internal fun submitGoal(text: String) = boundary.submitGoal(text)
    internal fun cancelGoal() = boundary.goalDiagnostics()?.let { boundary.cancelGoal(it.ref) }
    internal fun checkGoalBlockers() = boundary.goalDiagnostics()?.let { goal ->
        boundary.validateGoal(goal.ref, boundary.worldSnapshot()?.revision ?: -1,
            goal.requirements?.policies.orEmpty().toSet(), emptyMap())
    }

    internal fun evidenceDiagnostics() = boundary.evidenceDiagnostics()

    internal fun requestVisualText(request: VisualRequest): (() -> Unit)? {
        val pipeline = perception?.takeIf { it.token == request.token } ?: return null
        if (!pipeline.requestOcr(OcrSelection.CENTER, request.id)) return null
        return { pipeline.cancelOcr(request.id) }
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
        perception?.stop()
        perception = null
        pending.set(null)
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
            qualitySamples = 0
            firstReceivedNs = 0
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

    private companion object {
        val analyzer = Executors.newSingleThreadExecutor()
    }
}
