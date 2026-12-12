package com.beside.core.evidence

import com.beside.core.detection.DetectorEncoding
import com.beside.core.detection.DetectionObservation
import com.beside.core.detection.DetectionResult
import com.beside.core.ocr.OcrResult
import com.beside.core.ocr.OcrCandidateMapper
import com.beside.core.ocr.OcrUncertainty
import com.beside.core.quality.CaptureQualityAssessment
import com.beside.core.spatial.PairGeometry
import com.beside.core.spatial.PairTableStatus
import com.beside.core.spatial.PlaneSupport
import com.beside.core.spatial.SpatialFrame
import com.beside.core.spatial.SpatialFailure
import com.beside.core.spatial.SpatialProcessor
import com.beside.core.spatial.SpatialRelation
import com.beside.core.spatial.SpatialResult
import com.beside.core.spatial.SpatialUncertainty
import com.beside.core.spatial.TableContext
import com.beside.core.tracking.TrackLifecycle
import com.beside.core.tracking.TrackUncertainty
import com.beside.core.tracking.TrackVisibility
import com.beside.core.tracking.TrackingInputs
import com.beside.core.tracking.TrackingResult

sealed interface NormalizedEvidence {
    data class Batch(val capture: EvidenceCapture, val records: List<EvidenceDraft>) : NormalizedEvidence
    data class Rejected(val reason: EvidenceRejection) : NormalizedEvidence
}

/** Adapts producer outputs. An inferred candidate never gets a canonical world-object identifier. */
object EvidenceNormalizer {
    fun quality(sample: CaptureQualityAssessment): QualitySnapshot =
        QualitySnapshot(sample.metrics, sample.findings, sample.policy.version)

    fun detector(capture: EvidenceCapture, batch: DetectionResult.Candidates, quality: QualitySnapshot?,
        className: (Int) -> String?): NormalizedEvidence {
        if (!capture.matches(batch.observation) || batch.finishedElapsedNs !in
            batch.observation.receivedElapsedNs until batch.observation.deadlineNs) return invalid
        if (batch.detections.size > MAX_DETECTIONS) return capacity
        val source = EvidenceSource(EvidenceProducer.DETECTOR, batch.artifact.runtimeId, batch.artifact.modelId,
            batch.artifact.weightsSha256, batch.policy.version)
        val scale = when (batch.artifact.encoding) {
            DetectorEncoding.YOLOX_GRID -> ScoreScale.YOLOX_OBJECTNESS_TIMES_CLASS
            DetectorEncoding.NANODET_PLUS_DFL -> ScoreScale.NANODET_CLASS
            DetectorEncoding.YOLOE_XYWH -> ScoreScale.YOLOE_CLASS
        }
        val seen = HashSet<String>()
        val records = buildList {
            for (candidate in batch.detections) {
                val name = className(candidate.classIndex)
                val localId = TrackingInputs.candidateId(candidate)
                if (candidate.classIndex !in 0 until batch.artifact.classCount || name == null ||
                    candidate.tensorRow !in 0 until batch.artifact.rows || !candidate.scoreRaw.isFinite() ||
                    !seen.add(localId)) return invalid
                val subject = capture.detectionSubject(localId)
                val score = RawScore(candidate.scoreRaw.toDouble(), scale)
                val deadline = batch.observation.deadlineNs
                add(capture.draft(subject, source, localId, EvidencePredicate.CLASS, EvidenceValue.Text(name),
                    deadline, quality).copy(rawScore = score, producedElapsedNs = batch.finishedElapsedNs))
                add(capture.draft(subject, source, localId, EvidencePredicate.BBOX, EvidenceValue.Box(candidate.box),
                    deadline, quality).copy(frame = EvidenceFrame.Image(capture.observationId), rawScore = score,
                    producedElapsedNs = batch.finishedElapsedNs))
            }
        }
        return NormalizedEvidence.Batch(capture, immutable(records))
    }

    fun ocr(capture: EvidenceCapture, result: OcrResult.Candidates, quality: QualitySnapshot?): NormalizedEvidence {
        val request = result.request
        val origin = request.observation
        if (capture.token != origin.token || capture.observationId != origin.observationId ||
            capture.captureClockDomain != origin.captureClockDomain || capture.captureNs != origin.captureTimestampNs ||
            capture.receivedElapsedNs != origin.receivedElapsedNs || !request.localOcrConsent ||
            result.finishedElapsedNs !in origin.receivedElapsedNs until request.deadlineElapsedNs) return invalid
        if (result.lines.size > OcrCandidateMapper.MAX_LINES ||
            result.lines.sumOf { it.text.length.toLong() } > OcrCandidateMapper.MAX_TOTAL_CHARS) return capacity
        val allowed = request.objects.map { it.candidateId }.toSet()
        val source = EvidenceSource(EvidenceProducer.OCR, result.provider, "bundled-latin", result.modelVersion,
            result.candidateContractVersion)
        fun line(index: String, value: EvidenceValue.Text?, detail: EvidenceDetail.TextRegion, score: Float?) =
            capture.draft(EvidenceSubject(capture.observationId, SubjectKind.OCR_LINE, index), source, index,
                EvidencePredicate.LABEL_TEXT, value, request.deadlineElapsedNs, quality).copy(
                detail = detail, producedElapsedNs = result.finishedElapsedNs,
                rawScore = score?.let { RawScore(it.toDouble(), ScoreScale.ML_KIT_CONFIDENCE) })
        val lines = result.lines.mapIndexed { index, text ->
            if (text.candidateObjectIds.size > allowed.size || !allowed.containsAll(text.candidateObjectIds) ||
                text.candidateObjectIds.distinct().size != text.candidateObjectIds.size) return invalid
            val detail = EvidenceDetail.TextRegion(request.roi, text.box,
                immutable(text.candidateObjectIds.map { capture.detectionSubject(it) }),
                immutable((text.uncertainty + result.uncertainty + OcrUncertainty.IDENTITY_UNVERIFIED).sorted()))
            line("${request.requestId}:line-$index", EvidenceValue.Text(text.text), detail, text.confidenceRaw)
        }
        val records = lines.ifEmpty {
            listOf(line("${request.requestId}:roi", null, EvidenceDetail.TextRegion(request.roi, null, emptyList(),
                immutable((result.uncertainty + OcrUncertainty.NO_TEXT).sorted())), null))
        }
        return NormalizedEvidence.Batch(capture, immutable(records))
    }

    fun tracking(capture: EvidenceCapture, batch: DetectionResult.Candidates, result: TrackingResult.Candidates,
        quality: QualitySnapshot?): NormalizedEvidence {
        if (!capture.matches(batch.observation) || batch.observation != result.observation) return invalid
        if (batch.detections.size > MAX_DETECTIONS || result.tracks.size > 128) return capacity
        if (result.tracks.map { it.id }.distinct().size != result.tracks.size) return invalid
        val visibleLinks = result.tracks.filter { it.visibility == TrackVisibility.VISIBLE }.mapNotNull { it.supports.lastOrNull() }
        if (visibleLinks.distinct().size != visibleLinks.size) return invalid
        val boxes = batch.detections.associateBy(TrackingInputs::candidateId)
        val source = EvidenceSource(EvidenceProducer.TRACKER, "beside-bytetrack-style", null, null, result.policyVersion)
        val records = buildList {
            for (track in result.tracks) {
                if (track.id.token != capture.token) return invalid
                if (track.lifecycle in setOf(TrackLifecycle.LOST, TrackLifecycle.EXPIRED)) {
                    val key = "${track.id.trackerNamespace}:${track.id.sequence}"
                    add(capture.draft(EvidenceSubject(capture.observationId, SubjectKind.TRACK, key),
                        source, key, EvidencePredicate.TRACK_STATE, EvidenceValue.TrackState(track.lifecycle),
                        batch.observation.deadlineNs, quality).copy(detail = EvidenceDetail.Tracking(
                        track.id, track.lifecycle, immutable(track.uncertainty.sorted()))))
                    continue
                }
                if (track.visibility != TrackVisibility.VISIBLE ||
                    track.lifecycle !in setOf(TrackLifecycle.TENTATIVE, TrackLifecycle.CONFIRMED)) continue
                val link = track.supports.lastOrNull() ?: continue
                if (link.observationId != capture.observationId || track.lastSeenCaptureNs != capture.captureNs ||
                    boxes[link.candidateId]?.box != track.lastBox) continue
                val subject = capture.detectionSubject(link.candidateId)
                add(capture.draft(subject, source, "${track.id.trackerNamespace}:${track.id.sequence}",
                    EvidencePredicate.VISIBLE, EvidenceValue.Visible, batch.observation.deadlineNs, quality).copy(
                    detail = EvidenceDetail.Tracking(track.id, track.lifecycle,
                        immutable((track.uncertainty + TrackUncertainty.IDENTITY_UNVERIFIED).sorted())),
                    supports = listOf(capture.boxId(subject))))
            }
        }
        return NormalizedEvidence.Batch(capture, immutable(records))
    }

    fun image(capture: EvidenceCapture, batch: DetectionResult.Candidates, result: SpatialResult.Candidates,
        quality: QualitySnapshot?): NormalizedEvidence = spatial(capture, batch, result, quality, tableOnly = false)

    /** TABLE uses the real spatial validator and independent plane observations at the time of normalization. */
    fun table(capture: EvidenceCapture, batch: DetectionResult.Candidates, tracking: TrackingResult,
        context: TableContext, planeSupport: List<PlaneSupport>, quality: QualitySnapshot?,
        now: () -> Long, authorized: () -> Boolean): NormalizedEvidence {
        return when (val result = SpatialProcessor(now) { authorized() }
            .evaluate(batch, tracking, batch.observation, context, planeSupport)) {
            is SpatialResult.Candidates -> spatial(capture, batch, result, quality, tableOnly = true)
            is SpatialResult.Rejected -> NormalizedEvidence.Rejected(when (result.reason) {
                SpatialFailure.CANCELLED -> EvidenceRejection.CANCELLED
                SpatialFailure.EXPIRED -> EvidenceRejection.EXPIRED
                SpatialFailure.RESOURCE_LIMIT -> EvidenceRejection.CAPACITY
                else -> EvidenceRejection.INVALID_CONTEXT
            })
        }
    }

    private fun spatial(capture: EvidenceCapture, batch: DetectionResult.Candidates, result: SpatialResult.Candidates,
        quality: QualitySnapshot?, tableOnly: Boolean): NormalizedEvidence {
        if (!capture.matches(batch.observation) || result.observation != batch.observation) return invalid
        if (batch.detections.size > MAX_DETECTIONS || result.pairs.size > 120) return capacity
        val boxes = batch.detections.associateBy(TrackingInputs::candidateId)
        val source = EvidenceSource(EvidenceProducer.SPATIAL, "beside-spatial", null, null, result.policyVersion)
        val records = buildList {
            for (pair in result.pairs) {
                val a = pair.subject.detection
                val b = pair.reference.detection
                if (a.observationId != capture.observationId || b.observationId != capture.observationId ||
                    a == b || boxes[a.candidateId]?.box != pair.subject.box ||
                    boxes[b.candidateId]?.box != pair.reference.box) return invalid
                val geometry = if (tableOnly) {
                    pair.table?.takeIf { pair.tableStatus == PairTableStatus.EVALUATED } ?: continue
                } else pair.image
                if ((geometry.frame == SpatialFrame.TABLE) != tableOnly ||
                    geometry.deadlineElapsedNs > batch.observation.deadlineNs) return invalid
                val subject = capture.detectionSubject(a.candidateId)
                val peer = capture.detectionSubject(b.candidateId)
                val (frame, detail) = capture.geometryDetails(geometry) ?: return invalid
                for (relation in geometry.relations.sorted()) {
                    val kind = relation.toEvidenceKind() ?: continue
                    val key = "${geometry.frame}:${a.candidateId}:${b.candidateId}:${kind.name}"
                    add(capture.draft(subject, source, key, EvidencePredicate.RELATION,
                        EvidenceValue.Relation(kind, peer), geometry.deadlineElapsedNs, quality).copy(
                        frame = frame, detail = detail, supports = listOf(capture.boxId(subject), capture.boxId(peer))))
                }
            }
        }
        return NormalizedEvidence.Batch(capture, immutable(records))
    }

    private fun EvidenceCapture.geometryDetails(geometry: PairGeometry): Pair<EvidenceFrame, EvidenceDetail.Geometry>? {
        val uncertain = immutable((geometry.uncertainty + SpatialUncertainty.IDENTITY_UNVERIFIED).sorted())
        if (geometry.frame == SpatialFrame.IMAGE) {
            return EvidenceFrame.Image(observationId) to EvidenceDetail.Geometry(uncertain)
        }
        val origin = geometry.calibrationSource ?: return null
        if (geometry.supportIds.size !in 7..18) return null
        return EvidenceFrame.Table(origin) to EvidenceDetail.Geometry(uncertain,
            immutable(geometry.supportIds.dropLast(2)), immutable(geometry.supportIds.takeLast(2)))
    }

    private fun SpatialRelation.toEvidenceKind() = when (this) {
        SpatialRelation.IMAGE_NEAR, SpatialRelation.BOX_WITHIN, SpatialRelation.BOX_ENCLOSES -> null
        else -> RelationKind.valueOf(name)
    }

    private fun EvidenceCapture.matches(o: DetectionObservation) = token == o.token && observationId == o.observationId &&
        captureClockDomain == o.captureClockDomainId && captureNs == o.captureTimestampNs && receivedElapsedNs == o.receivedElapsedNs

    private fun EvidenceCapture.detectionSubject(id: String) = EvidenceSubject(observationId, SubjectKind.DETECTION_CANDIDATE, id)
    private fun EvidenceCapture.boxId(subject: EvidenceSubject) =
        EvidenceId(token, observationId, EvidenceProducer.DETECTOR, subject.localId, EvidencePredicate.BBOX)

    private fun EvidenceCapture.draft(subject: EvidenceSubject, source: EvidenceSource, key: String,
        predicate: EvidencePredicate, value: EvidenceValue?, deadline: Long, quality: QualitySnapshot?) =
        EvidenceDraft(EvidenceId(token, observationId, source.producer, key, predicate), this, subject, source, value,
            if (value == null) EpistemicStatus.UNKNOWN else EpistemicStatus.INFERRED, deadline, observationQuality = quality)

    private val invalid = NormalizedEvidence.Rejected(EvidenceRejection.INVALID_CONTEXT)
    private val capacity = NormalizedEvidence.Rejected(EvidenceRejection.CAPACITY)
    private const val MAX_DETECTIONS = 16
}
