package com.beside.android.camera

import android.content.Context
import android.graphics.ImageFormat
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import com.beside.android.LiveRecognitionTrace
import com.beside.core.detection.*
import com.beside.core.evidence.EvidenceCapture
import com.beside.core.evidence.EvidenceNormalizer
import com.beside.core.evidence.EvidenceRejection
import com.beside.core.evidence.NormalizedEvidence
import com.beside.core.evidence.QualitySnapshot
import com.beside.core.ocr.*
import com.beside.core.quality.CaptureQualityDecision
import com.beside.core.safety.CaptureToken
import com.beside.core.safety.SessionBoundary
import com.beside.core.safety.VisualCaptureFailure
import com.beside.core.spatial.SpatialProcessor
import com.beside.core.spatial.SpatialResult
import com.beside.core.tracking.*
import com.beside.core.scheduler.*
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal data class PerceptionUpdate(
    val detections: DetectionResult.Candidates,
    val tracking: TrackingResult,
    val spatial: SpatialResult,
    val preprocessNs: Long,
    val inferenceNs: Long,
    val decodeNs: Long,
    val trackerNs: Long,
    val spatialNs: Long,
    val endToEndNs: Long,
    val coldInference: Boolean,
    val triedSearchCrop: Boolean,
)

internal enum class OcrSelection { CENTER, TOP_DETECTION }
internal data class OcrDiagnostic(val request: OcrRequest, val result: OcrResult?, val elapsedNs: Long?)

/** One generation of experimental candidates. No world-state, persistence or communication interface. */
internal class HandsetPerception(
    context: Context,
    val token: CaptureToken,
    val model: DetectorModel?,
    private val boundary: SessionBoundary,
    private val continuousDetection: () -> Boolean = { true },
    private val cameraAdmits: (CaptureToken) -> Boolean,
) {
    private data class OcrDemand(val selection: OcrSelection, val startedNs: Long, val voiceRequestId: String?)
    private val directory = File(context.noBackupFilesDir, "perception-models")
    private val assets = context.applicationContext.assets
    private val demand = AtomicReference<OcrDemand?>()
    private val ocrOutstanding = AtomicBoolean()
    private var ocrPermit: OcrDemand? = null // Guarded by this pipeline's monitor.
    private val pendingLabels = AtomicReference<Pair<DetectionResult.Candidates, OcrResult.Candidates>?>()
    private val clockDomain = UUID.randomUUID().toString()
    private val now = SystemClock::elapsedRealtimeNanos
    private val detectionPolicy = DetectionPolicy(.08f, .5f, 200, 16)
    private val tracker = SessionCandidateTracker(token, TrackingPolicy(
        .08f, .30f, .22, .02, .10, 2, 850_000_000L, 2_000_000_000L,
        DETECTION_DEADLINE_NS, 128, 16, 10_000,
    ), now, ::admits)
    private val spatial = SpatialProcessor(now, ::admits)

    @Volatile private var retired = false
    private var lastOfferNs = -DETECTION_INTERVAL_NS // Analyzer thread only.
    private var runtime: OnnxDetector? = null // Detector worker only.
    private var previousMapping: DetectionImageMapping? = null // Detector worker only.
    private var firstInference = true
    private var lastCaptureNs = -1L
    @Volatile var modelStatus = if (model == null) ModelStatus.DISABLED else ModelStatus.WAITING
        private set
    @Volatile var modelLoadNs: Long? = null
        private set
    @Volatile private var published: PerceptionUpdate? = null
    val latest: PerceptionUpdate?
        get() = published?.takeIf { admits(token) && now() < it.detections.observation.deadlineNs }
    @Volatile var ocr: OcrDiagnostic? = null
        private set
    @Volatile var ocrStatus = "Idle"
        private set
    @Volatile var failure: String? = null
        private set
    @Volatile var completed = 0L
        private set
    @Volatile var busySkipped = 0L
        private set
    @Volatile var qualitySkipped = 0L
        private set
    @Volatile var rejected = 0L
        private set
    val workerOccupied get() = slot.get()
    internal val ocrWorkerOccupied get() = ocrAdapter.busy()
    fun schedulerDiagnostics() = boundary.schedulerDiagnostics()

    private fun admits(expected: CaptureToken) = !retired && token == expected && cameraAdmits(expected)

    fun start() {
        owner.set(this)
        if (model == null) return
        val preferred = if (model == DetectorModel.YOLOE_EXPANDED)
            DetectorModel.YOLOE.classNames + listOf("fan", "ceiling fan", "standing fan", "table fan") else emptyList()
        boundary.noteVisualVocabulary(token, model.classNames, preferred)
        // Only warm when no earlier native job is still draining. A later frame can load instead.
        if (!slot.compareAndSet(false, true)) return
        worker.execute { try { prepareRuntime() } finally { finishWork() } }
    }

    @Synchronized fun requestOcr(selection: OcrSelection, voiceRequestId: String? = null): Boolean {
        if (!admits(token) || owner.get() !== this) return false
        ocrStatusNow()
        if (!ocrOutstanding.compareAndSet(false, true)) return false
        ocrStatus = "Waiting for an eligible camera observation"
        ocr = null
        val permit = OcrDemand(selection, now(), voiceRequestId)
        ocrPermit = permit
        demand.set(permit)
        return true
    }

    @Synchronized fun cancelOcr(voiceRequestId: String) {
        if (ocrPermit?.voiceRequestId == voiceRequestId) cancelOcr()
    }

    @Synchronized fun cancelOcr() {
        ocrPermit = null
        ocr?.let { ocrAdapter.cancel(it.request.requestId) }
        demand.set(null)
        ocrOutstanding.set(false)
        ocr = null
        ocrStatus = "Cancelled"
        pendingLabels.set(null)
    }

    @Synchronized fun ocrStatusNow(): String {
        val request = demand.get()
        if (request != null && now() - request.startedNs >= OCR_DEADLINE_NS && demand.compareAndSet(request, null)) {
            ocrOutstanding.set(false)
            ocrPermit = null
            ocrStatus = "Expired before frame admission"
        }
        return ocrStatus
    }

    /** Called inside the CameraX lease. The returned packet contains no ImageProxy or plane reference. */
    fun copy(image: ImageProxy, sample: CaptureQualityDiagnostic): ((Boolean) -> Unit)? {
        val candidate = model
        val observation = sample.capture
        val received = observation.receivedElapsedNs
        val visual = boundary.pendingVisualRequest(token)
        val visualDetection = visual?.takeIf { received >= it.openedNs && boundary.needsVisualDetection(token) }
        val detect = continuousDetection() || visualDetection != null
        if (!detect && demand.get() == null) return null
        val qualityEligible = sample.assessment.decision == CaptureQualityDecision.UNKNOWN
        val capture = EvidenceCapture(token, observation.observationId, observation.captureTimestampNs, clockDomain,
            received, observation.receivedUtc)
        // Report real local capacity to the session owner. This feasibility path is not goal authorization.
        boundary.schedulePerception(SchedulerFrame(capture, qualityEligible, received + DETECTION_DEADLINE_NS),
            SchedulerResources(candidate != null && !slot.get(), !ocrAdapter.busy(),
            if(slot.get()) 1 else 0, null,
            boundary.evidenceDiagnostics()?.let { it.size < it.capacity } == true, ResourceOrigin.OBSERVED))
        val request = demand.get()?.takeIf {
            received >= it.startedNs && now() - it.startedNs < OCR_DEADLINE_NS &&
                (it.voiceRequestId == null || qualityEligible)
        }
        val resolveTaskLabel = request?.voiceRequestId != null && modelStatus == ModelStatus.READY &&
            boundary.hasPendingGoal(token)
        val detectorEligible = (resolveTaskLabel || (detect && request?.voiceRequestId == null)) &&
            candidate != null && qualityEligible &&
            modelStatus in setOf(ModelStatus.WAITING, ModelStatus.LOADING, ModelStatus.READY)
        if (visualDetection != null) {
            val problem = when {
                candidate == null || modelStatus in setOf(ModelStatus.MISSING, ModelStatus.HASH_MISMATCH,
                    ModelStatus.INCOMPATIBLE) -> VisualCaptureFailure.DETECTOR_UNAVAILABLE
                !qualityEligible -> VisualCaptureFailure.QUALITY
                else -> null
            }
            if (problem != null) boundary.noteVisualFailure(visualDetection, problem)
        }
        LiveRecognitionTrace.write {
            "frame request=${visual?.id} observation=${sample.observationId} " +
                "size=${observation.width}x${observation.height} rotation=${observation.rotationDegrees} " +
                "quality=${sample.assessment.decision}/${sample.assessment.findings} " +
                "qualityMs=${LiveRecognitionTrace.ms(sample.evaluationDurationNs)} eligible=$detectorEligible " +
                "model=$modelStatus occupied=${slot.get()}"
        }
        if (!detectorEligible && request == null) {
            if (sample.assessment.decision == CaptureQualityDecision.REJECTION_CANDIDATE) qualitySkipped++
            return null
        }
        // A voice request owns a bounded acquisition window. Let its first eligible frame use the slot.
        if ((visualDetection == null && received - lastOfferNs < DETECTION_INTERVAL_NS) || !admits(token)) return null
        if (!slot.compareAndSet(false, true)) { busySkipped++; return null }
        if (detectorEligible && modelStatus == ModelStatus.WAITING && request == null && visualDetection == null) {
            worker.execute { try { prepareRuntime() } finally { finishWork() } }
            return null
        }
        lastOfferNs = received
        val crop = observation.crop
        return try {
            require(image.format == ImageFormat.YUV_420_888 && image.planes.size == 3)
            fun plane(index: Int, width: Int, height: Int) = image.planes[index].let {
                OcrYuvPlane(it.buffer, width, height, it.rowStride, it.pixelStride)
            }
            val pixels = Yuv420Roi.extract(observation.width, observation.height, crop,
                plane(0, observation.width, observation.height),
                plane(1, (observation.width + 1) / 2, (observation.height + 1) / 2),
                plane(2, (observation.width + 1) / 2, (observation.height + 1) / 2))
            // Camera calls this once, after closing the frame, even if its lease expired.
            val dispatch: (Boolean) -> Unit = { leaseValid ->
                if (leaseValid && admits(token)) worker.execute {
                    try {
                        process(candidate, observation, pixels, detectorEligible, request,
                            EvidenceNormalizer.quality(sample.assessment))
                    }
                    catch (_: Exception) { reject("Invalid perception input or worker failure") }
                    finally { pixels.fill(0); finishWork() }
                } else {
                    pixels.fill(0)
                    releaseSlot()
                }
            }
            dispatch
        } catch (_: RuntimeException) {
            failure = "Unsupported camera crop or YUV layout"
            releaseSlot()
            null
        }
    }

    private fun ensureRuntime(): OnnxDetector? {
        val candidate = model ?: return null
        if (!admits(token)) return null
        runtime?.let { return it }
        if (modelStatus != ModelStatus.WAITING) return null
        modelStatus = ModelStatus.LOADING
        val started = now()
        try {
            runtime = OnnxDetector.load(directory, candidate) {
                assets.open("perception-models/${candidate.fileName}")
            }
            nativeOwner.set(this)
            modelStatus = ModelStatus.READY
        } catch (failure: ModelUnavailable) {
            modelStatus = failure.status
        } catch (_: Exception) {
            modelStatus = ModelStatus.INCOMPATIBLE
        } catch (_: LinkageError) {
            modelStatus = ModelStatus.INCOMPATIBLE
        } finally {
            modelLoadNs = now() - started
        }
        return runtime
    }

    private fun prepareRuntime() {
        val engine = ensureRuntime() ?: return
        if (model?.centeredLetterbox != true || !firstInference || !admits(token) ||
            boundary.pendingVisualRequest(token) != null) return
        val side = model.artifact.inputSide
        val blank = FloatArray(3 * side * side) { 114f / 255f }
        val started = now()
        val warmed = try {
            engine.infer(blank).fill(0f)
            firstInference = false
            true
        } catch (_: Exception) {
            false
        } finally {
            blank.fill(0f)
        }
        LiveRecognitionTrace.write { "warmup model=${model.id} success=$warmed elapsedMs=${LiveRecognitionTrace.ms(now() - started)}" }
    }

    private fun process(candidate: DetectorModel?, frame: CaptureDiagnostic, pixels: IntArray, detect: Boolean,
        request: OcrDemand?, quality: QualitySnapshot) {
        if (!admits(token)) return
        val observation = DetectionObservation(frame.observationId, token, frame.receivedElapsedNs,
            frame.receivedElapsedNs + DETECTION_DEADLINE_NS, frame.captureTimestampNs, clockDomain)
        val capture = EvidenceCapture(token, frame.observationId, frame.captureTimestampNs, clockDomain,
            frame.receivedElapsedNs, frame.receivedUtc)
        if (frame.captureTimestampNs <= lastCaptureNs) { reject("Out-of-order capture"); return }
        lastCaptureNs = frame.captureTimestampNs
        var detections: DetectionResult.Candidates? = null
        val search = boundary.pendingVisualRequest(token)?.takeIf { it.openedNs <= observation.receivedElapsedNs }
        if (detect && candidate != null) ensureRuntime()?.let { engine ->
            val fullMapping = DetectionImageMapping(frame.width, frame.height, candidate.artifact.inputSide,
                candidate.letterbox, frame.crop.left, frame.crop.top, frame.crop.width, frame.crop.height,
                frame.rotationDegrees, candidate.centeredLetterbox)
            val started = now()
            fun fresh() = admits(token) && now() < observation.deadlineNs
            val policy = when (candidate) {
                DetectorModel.YOLOE_EXPANDED -> expandedDetectionPolicy
                DetectorModel.YOLOE -> yoloeDetectionPolicy
                else -> detectionPolicy
            }
            val adapter = CandidateDetectorAdapter(candidate.artifact, policy, now, ::admits)
            val targetClass = search?.searchLabel?.let(candidate.classNames::indexOf) ?: -1
            val targetClasses = if (targetClass < 0) emptySet() else candidate.classNames.indices.filterTo(mutableSetOf()) {
                search?.matchesSearchLabel(candidate.classNames[it]) == true
            }
            var preprocessNs = 0L
            var inferenceNs = 0L
            val cold = firstInference
            fun detectRegion(regionPixels: IntArray, mapping: DetectionImageMapping, region: String): DetectionResult {
                val before = now()
                val tensor = DetectorTensor.build(regionPixels, mapping, ::fresh)
                preprocessNs += now() - before
                if (tensor == null) return DetectionResult.Rejected(
                    if (admits(token)) DetectionFailure.EXPIRED else DetectionFailure.CANCELLED)
                return try {
                    adapter.detect(tensor, observation, mapping) { input ->
                        val beforeInference = now()
                        firstInference = false
                        val raw = try { engine.infer(input) } finally { inferenceNs += now() - beforeInference }
                        LiveRecognitionTrace.write {
                            rawPredictionSummary(raw, candidate, targetClass, "${search?.id}/${observation.observationId}/$region")
                        }
                        raw
                    }
                } finally { tensor.fill(0f) }
            }
            var result = detectRegion(pixels, fullMapping, "full")
            var triedCrop = false
            fun DetectionResult.answersSearch() = this is DetectionResult.Candidates &&
                this.detections.any { it.scoreRaw >= .30f && (search?.describesScene == true || it.classIndex in targetClasses) }
            val cropDeadline = minOf(observation.deadlineNs, search?.deadlineNs ?: 0)
            val elapsed = now() - started
            if (candidate.centeredLetterbox && result is DetectionResult.Candidates &&
                (targetClasses.isNotEmpty() || search?.describesScene == true) &&
                !result.answersSearch() && fresh() && cropDeadline - now() > 2 * elapsed + 250_000_000L) {
                val hint = if (candidate == DetectorModel.YOLOE_EXPANDED) result.detections.firstOrNull {
                    it.classIndex in targetClasses &&
                        (it.box.right - it.box.left) * (it.box.bottom - it.box.top) <
                        .10 * fullMapping.cropWidth / frame.width * fullMapping.cropHeight / frame.height
                } else null
                val region = if (candidate == DetectorModel.YOLOE_EXPANDED && hint == null) null
                    else searchCrop(fullMapping, hint?.box)
                if (region != null && boundary.pendingVisualRequest(token) === search) {
                    val offsetX = region.cropLeft - fullMapping.cropLeft
                    val offsetY = region.cropTop - fullMapping.cropTop
                    val cropped = IntArray(region.cropWidth * region.cropHeight)
                    triedCrop = true
                    val retry = try {
                        for (y in 0 until region.cropHeight) {
                            val offset = (offsetY + y) * fullMapping.cropWidth + offsetX
                            pixels.copyInto(cropped, y * region.cropWidth, offset, offset + region.cropWidth)
                        }
                        detectRegion(cropped, region, if (hint == null) "center" else "target")
                    } finally { cropped.fill(0) }
                    if (retry.answersSearch() && boundary.pendingVisualRequest(token) === search && now() < cropDeadline)
                        result = retry
                }
            }
            if (result is DetectionResult.Candidates) {
                val mapping = result.mapping
                val beforeTrack = now()
                pendingLabels.getAndSet(null)?.let { (origin, labels) -> tracker.annotateCurrent(origin, labels) }
                val changedGeometry = previousMapping?.let { it != mapping } ?: false
                val tracking = tracker.update(TrackingInputs.fromDetection(result, cameraMoved = changedGeometry)
                    .copy(cameraContinuityUnknown = true))
                val afterTrack = now()
                val spatialResult = spatial.evaluate(result, tracking, observation)
                val finished = now()
                if (fresh()) {
                    val detectorRecords = EvidenceNormalizer.detector(capture, result, quality, candidate.classNames::getOrNull)
                    val normalized = listOf(detectorRecords) +
                        (if (tracking is TrackingResult.Candidates) listOf(
                            EvidenceNormalizer.tracking(capture, result, tracking, quality)) else emptyList()) +
                        (if (spatialResult is SpatialResult.Candidates) listOf(
                            EvidenceNormalizer.image(capture, result, spatialResult, quality)) else emptyList())
                    val combined = NormalizedEvidence.Batch(capture,
                        normalized.filterIsInstance<NormalizedEvidence.Batch>().flatMap { it.records })
                    val batchAdmission = admitEvidence(if (detectorRecords is NormalizedEvidence.Batch) combined
                        else detectorRecords)
                    // Optional tracking or relation records must not take valid frame-local detections with them.
                    val admission = if (detectorRecords is NormalizedEvidence.Batch &&
                        combined.records.size > detectorRecords.records.size && fresh() &&
                        batchAdmission.rejection != null) admitEvidence(detectorRecords) else batchAdmission
                    LiveRecognitionTrace.write {
                        val labels = result.detections.joinToString { "${candidate.classNames[it.classIndex]}:${it.scoreRaw}" }
                        val tracks = (tracking as? TrackingResult.Candidates)?.tracks.orEmpty()
                            .joinToString { "${it.id.sequence}/${it.lifecycle}/${it.uncertainty}" }
                        "decoded request=${search?.id} observation=${observation.observationId} labels=[$labels] " +
                            "preNmsDiscarded=${result.preNmsDiscarded} capped=${result.resultLimitDiscarded} " +
                            "tracks=[$tracks] trackingRejection=${(tracking as? TrackingResult.Rejected)?.reason} " +
                            "admitted=${admission.inserted}/${admission.rejection} bundle=${batchAdmission.rejection} " +
                            "inferenceMs=${LiveRecognitionTrace.ms(inferenceNs)} crop=$triedCrop"
                    }
                    if (admission.rejection == null)
                        boundary.noteVisualFrame(capture, frame.rotationDegrees, observation.deadlineNs)
                    else if (search != null) boundary.noteVisualFailure(search,
                        if (admission.rejection == EvidenceRejection.EXPIRED) VisualCaptureFailure.EXPIRED
                        else VisualCaptureFailure.EVIDENCE_REJECTED)
                    detections = result
                    if (tracking is TrackingResult.Candidates) previousMapping = mapping
                    published = PerceptionUpdate(result, tracking, spatialResult, preprocessNs, inferenceNs,
                        beforeTrack - started - preprocessNs - inferenceNs, afterTrack - beforeTrack, finished - afterTrack,
                        afterTrack - frame.receivedElapsedNs, cold, triedCrop)
                    completed++
                    failure = (tracking as? TrackingResult.Rejected)?.reason?.name
                } else {
                    if (search != null && admits(token)) boundary.noteVisualFailure(search, VisualCaptureFailure.EXPIRED)
                    reject("Perception deadline or cancellation")
                }
            } else {
                val reason = (result as DetectionResult.Rejected).reason
                if (search != null && reason != DetectionFailure.CANCELLED)
                    boundary.noteVisualFailure(search, if (reason == DetectionFailure.EXPIRED)
                        VisualCaptureFailure.EXPIRED else VisualCaptureFailure.EVIDENCE_REJECTED)
                reject(reason.name)
            }
        }
        if (request != null && admits(token) && demand.compareAndSet(request, null)) {
            submitOcr(request, frame, pixels, detections, capture, quality)
        }
    }

    private fun rawPredictionSummary(raw: FloatArray, model: DetectorModel, target: Int, scope: String): String {
        val artifact = model.artifact
        val best = FloatArray(artifact.classCount)
        var targetMax = 0f
        var belowThreshold = 0
        for (row in 0 until artifact.rows) {
            val offset = row * artifact.columns
            val objectness = if (artifact.classOffset == 5) raw[offset + 4] else 1f
            var winner = 0
            var score = 0f
            for (label in best.indices) {
                val value = raw[offset + artifact.classOffset + label] * objectness
                if (value > score) { winner = label; score = value }
                if (label == target) targetMax = maxOf(targetMax, value)
                if (artifact.encoding != DetectorEncoding.YOLOE_XYWH) best[label] = maxOf(best[label], value)
            }
            best[winner] = maxOf(best[winner], score)
            if (score < .08f) belowThreshold++
        }
        val leaders = best.indices.sortedByDescending { best[it] }.take(8)
            .joinToString { "${model.classNames[it]}:${best[it]}" }
        return "raw request/observation/region=$scope top=[$leaders] rowsBelowThreshold=$belowThreshold/${artifact.rows} " +
            "target=${model.classNames.getOrNull(target)} targetAnyRow=$targetMax targetMapped=${best.getOrNull(target)}"
    }

    @Synchronized private fun submitOcr(demand: OcrDemand, frame: CaptureDiagnostic, pixels: IntArray,
        detections: DetectionResult.Candidates?, capture: EvidenceCapture, quality: QualitySnapshot) {
        if (ocrPermit !== demand || !admits(token)) return
        fun finish(status: String) {
            ocrPermit = null
            ocrStatus = status
            ocrOutstanding.set(false)
        }
        val deadline = demand.startedNs + OCR_DEADLINE_NS
        if (now() >= deadline) { finish("Expired before OCR submission"); return }
        val crop = frame.crop
        val roi = when (demand.selection) {
            OcrSelection.CENTER -> PixelRegion(crop.left + crop.width / 4, crop.top + crop.height / 4,
                crop.right - crop.width / 4, crop.bottom - crop.height / 4)
            OcrSelection.TOP_DETECTION -> detections?.detections?.firstOrNull()?.box?.let { box ->
                PixelRegion(floor(box.left * frame.width).toInt().coerceAtLeast(crop.left),
                    floor(box.top * frame.height).toInt().coerceAtLeast(crop.top),
                    ceil(box.right * frame.width).toInt().coerceAtMost(crop.right),
                    ceil(box.bottom * frame.height).toInt().coerceAtMost(crop.bottom))
            }
        }
        if (roi == null) { finish("No detector region on the requested observation"); return }
        val request = OcrRequest(demand.voiceRequestId ?: UUID.randomUUID().toString(), OcrObservation(frame.observationId,
            token, frame.captureTimestampNs, clockDomain, frame.receivedElapsedNs), frame.width, frame.height,
            roi, frame.rotationDegrees, deadline, true, detections?.detections.orEmpty().map {
                OcrObjectRegion(TrackingInputs.candidateId(it), frame.observationId, it.box)
            })
        ocr = OcrDiagnostic(request, null, null)
        ocrStatus = "Reading requested ROI"
        val failure = ocrAdapter.submitPackedCrop(request, crop, pixels) { result ->
            synchronized(this) {
                if (!admits(token) || ocrPermit !== demand || ocr?.request?.requestId != request.requestId) {
                    return@synchronized
                }
                if (result is OcrResult.Candidates) {
                    val evidence = EvidenceNormalizer.ocr(capture, result, quality)
                    boundary.admitEvidence(token, evidence) {
                        admits(token) && (demand.voiceRequestId == null ||
                            boundary.pendingVisualRequest(token)?.id == demand.voiceRequestId)
                    }
                    if (detections != null && latest?.detections === detections &&
                        now() < detections.observation.deadlineNs) pendingLabels.set(detections to result)
                }
                ocr = OcrDiagnostic(request, result, now() - demand.startedNs)
                finish(if (result is OcrResult.Rejected) result.reason.name else "Historical ROI result")
            }
        }
        if (failure != null) {
            ocr = OcrDiagnostic(request, OcrResult.Rejected(failure), now() - demand.startedNs)
            finish(failure.name)
        }
    }

    @Synchronized private fun admitEvidence(normalized: NormalizedEvidence) =
        boundary.admitEvidence(token, normalized) { admits(token) }

    private fun reject(reason: String) {
        rejected++
        failure = reason
        LiveRecognitionTrace.write { "perception rejected=$reason count=$rejected" }
    }

    // Idle cleanup and native execution are serialized on the same process-wide worker.
    @Synchronized fun stop() {
        retired = true
        owner.compareAndSet(this, null)
        cancelOcr()
        published = null
        if (nativeOwner.get() === this) worker.execute { cleanupRetired() }
    }

    private fun closeRuntime() {
        val engine = runtime
        runtime = null
        try { engine?.close() } catch (_: Exception) { failure = "Runtime cleanup failed" }
    }

    private fun cleanupRetired() {
        if (!retired) return
        if (nativeOwner.compareAndSet(this, null)) closeRuntime()
        tracker.close()
        published = null
        ocr = null
    }

    private fun releaseSlot() {
        slot.set(false)
    }

    private fun finishWork() {
        try { cleanupRetired() } finally { releaseSlot() }
    }

    companion object {
        internal val yoloeDetectionPolicy = DetectionPolicy(.08f, .7f, 200, 16)
        internal val expandedDetectionPolicy = DetectionPolicy(.08f, .7f, 200, 16, minimumClassGap = .04f)
        private const val DETECTION_INTERVAL_NS = 400_000_000L
        private const val DETECTION_DEADLINE_NS = 1_500_000_000L
        private const val OCR_DEADLINE_NS = 4_000_000_000L
        private val worker = Executors.newSingleThreadExecutor()
        private val slot = AtomicBoolean()
        private val owner = AtomicReference<HandsetPerception?>()
        private val nativeOwner = AtomicReference<HandsetPerception?>()
        private val ocrAdapter by lazy { MlKitRoiOcr({ token -> owner.get()?.admits(token) == true },
            reuseAcrossGenerations = true) }
    }
}

internal fun searchCrop(mapping: DetectionImageMapping, hint: ImageBox?): DetectionImageMapping? {
    val insetX = mapping.cropWidth * 7 / 40
    val insetY = mapping.cropHeight * 7 / 40
    if (hint == null && (insetX == 0 || insetY == 0)) return null
    val width = if (hint == null) mapping.cropWidth - 2 * insetX else (mapping.cropWidth * .40).roundToInt()
    val height = if (hint == null) mapping.cropHeight - 2 * insetY else (mapping.cropHeight * .40).roundToInt()
    if (width == 0 || height == 0 || (width == mapping.cropWidth && height == mapping.cropHeight)) return null
    // Decoded boxes are already in unrotated source coordinates.
    val left = if (hint == null) insetX else
        (((hint.left + hint.right) / 2 * mapping.sourceWidth - mapping.cropLeft) - width / 2.0)
            .roundToInt().coerceIn(0, mapping.cropWidth - width)
    val top = if (hint == null) insetY else
        (((hint.top + hint.bottom) / 2 * mapping.sourceHeight - mapping.cropTop) - height / 2.0)
            .roundToInt().coerceIn(0, mapping.cropHeight - height)
    return mapping.copy(cropLeft = mapping.cropLeft + left, cropTop = mapping.cropTop + top,
        cropWidth = width, cropHeight = height)
}
