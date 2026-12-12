package com.beside.core.evidence

import com.beside.core.safety.CaptureToken
import com.beside.core.ocr.OcrCandidateMapper

internal fun validate(draft: EvidenceDraft, token: CaptureToken, now: Long): EvidenceRejection? {
    val capture = draft.capture
    val subject = draft.subject
    val id = draft.id
    val source = draft.source
    if (draft.schemaVersion != EVIDENCE_SCHEMA) return EvidenceRejection.UNSUPPORTED_VERSION
    if (token != capture.token || token != id.token || draft.context != EvidenceContext() ||
        subject.observationId != capture.observationId || id.observationId != capture.observationId ||
        !capture.observationId.identifier(256) || !capture.captureClockDomain.identifier(128) ||
        capture.captureNs < 0 || capture.receivedElapsedNs !in 0..now ||
        draft.producedElapsedNs?.let { it !in capture.receivedElapsedNs..now } == true) return EvidenceRejection.INVALID_CONTEXT
    if (draft.expiresElapsedNs <= now) return EvidenceRejection.EXPIRED
    if (!subject.localId.identifier(192) || !id.producerKey.identifier(400) || id.producer != source.producer ||
        !source.provider.identifier(192) || !source.policyVersion.identifier(128) ||
        source.modelId?.identifier(128) == false || source.modelVersion?.identifier(128) == false ||
        draft.observationQuality?.policyVersion?.identifier(128) == false ||
        draft.rawScore?.value?.isFinite() == false ||
        (draft.value == null) != (draft.epistemicStatus == EpistemicStatus.UNKNOWN)) {
        return EvidenceRejection.INVALID_RECORD
    }
    val valid = when (source.producer) {
        EvidenceProducer.DETECTOR -> detectorRecord(draft)
        EvidenceProducer.OCR -> ocrRecord(draft)
        EvidenceProducer.TRACKER -> trackingRecord(draft)
        EvidenceProducer.SPATIAL -> spatialRecord(draft)
    }
    return if (valid) null else EvidenceRejection.INVALID_RECORD
}

private fun detectorRecord(draft: EvidenceDraft): Boolean {
    if (draft.subject.kind != SubjectKind.DETECTION_CANDIDATE || draft.detail != null ||
        draft.source.modelId == null || draft.source.modelVersion == null ||
        draft.rawScore?.scale !in setOf(ScoreScale.YOLOX_OBJECTNESS_TIMES_CLASS, ScoreScale.NANODET_CLASS, ScoreScale.YOLOE_CLASS) ||
        draft.epistemicStatus !in setOf(EpistemicStatus.INFERRED, EpistemicStatus.CONTRADICTED)) return false
    return when (draft.id.predicate) {
        EvidencePredicate.CLASS -> draft.frame == null && draft.value is EvidenceValue.Text && draft.value.text.identifier(128)
        EvidencePredicate.BBOX -> draft.frame == EvidenceFrame.Image(draft.capture.observationId) && draft.value is EvidenceValue.Box
        else -> false
    }
}

private fun ocrRecord(draft: EvidenceDraft): Boolean {
    val region = draft.detail as? EvidenceDetail.TextRegion ?: return false
    return draft.id.predicate == EvidencePredicate.LABEL_TEXT && draft.subject.kind == SubjectKind.OCR_LINE &&
        draft.frame == null && draft.source.modelId != null &&
        draft.rawScore?.let { it.scale == ScoreScale.ML_KIT_CONFIDENCE } != false &&
        region.candidateObjects.size <= 64 && region.candidateObjects.all {
            it.observationId == draft.capture.observationId && it.kind == SubjectKind.DETECTION_CANDIDATE &&
                it.localId.identifier(192)
        } && when (draft.epistemicStatus) {
            EpistemicStatus.UNKNOWN -> draft.rawScore == null
            EpistemicStatus.INFERRED, EpistemicStatus.CONTRADICTED ->
                (draft.value as? EvidenceValue.Text)?.text?.identifier(OcrCandidateMapper.MAX_LINE_CHARS) == true
            else -> false
        }
}

private fun trackingRecord(draft: EvidenceDraft): Boolean {
    val tracking = draft.detail as? EvidenceDetail.Tracking ?: return false
    if (draft.id.predicate == EvidencePredicate.TRACK_STATE) return draft.subject.kind == SubjectKind.TRACK && draft.frame == null && draft.rawScore == null &&
        draft.supports.isEmpty() && draft.contradicts.isEmpty() &&
        tracking.track.token == draft.capture.token && tracking.track.sequence > 0 &&
        tracking.track.trackerNamespace.identifier(128) &&
        tracking.lifecycle in setOf(com.beside.core.tracking.TrackLifecycle.LOST, com.beside.core.tracking.TrackLifecycle.EXPIRED) &&
        draft.value == EvidenceValue.TrackState(tracking.lifecycle) && draft.epistemicStatus == EpistemicStatus.INFERRED
    return draft.id.predicate == EvidencePredicate.VISIBLE && draft.subject.kind == SubjectKind.DETECTION_CANDIDATE &&
        tracking.lifecycle in setOf(com.beside.core.tracking.TrackLifecycle.TENTATIVE, com.beside.core.tracking.TrackLifecycle.CONFIRMED) &&
        draft.value == EvidenceValue.Visible && draft.epistemicStatus == EpistemicStatus.INFERRED &&
        draft.frame == null && draft.rawScore == null && tracking.track.token == draft.capture.token &&
        tracking.track.sequence > 0 && tracking.track.trackerNamespace.identifier(128)
}

private fun spatialRecord(draft: EvidenceDraft): Boolean {
    val relation = draft.value as? EvidenceValue.Relation ?: return false
    val detail = draft.detail as? EvidenceDetail.Geometry ?: return false
    if (draft.id.predicate != EvidencePredicate.RELATION || draft.rawScore != null ||
        draft.epistemicStatus !in setOf(EpistemicStatus.INFERRED, EpistemicStatus.CONTRADICTED) ||
        draft.subject.kind != SubjectKind.DETECTION_CANDIDATE ||
        relation.reference.kind != SubjectKind.DETECTION_CANDIDATE || relation.reference == draft.subject ||
        relation.reference.observationId != draft.capture.observationId || !relation.reference.localId.identifier(192)) return false
    return when (val frame = draft.frame) {
        is EvidenceFrame.Image -> frame.observationId == draft.capture.observationId &&
            relation.kind in IMAGE_RELATIONS && detail.calibrationSupportIds.isEmpty() && detail.planeSupportIds.isEmpty()
        is EvidenceFrame.Table -> {
            val origin = frame.calibration.observation
            val provenance = detail.calibrationSupportIds + detail.planeSupportIds
            relation.kind !in IMAGE_RELATIONS && origin.token == draft.capture.token &&
                frame.calibration.version.identifier(128) && frame.calibration.sceneEpoch.identifier(128) &&
                listOf(frame.calibration.table.id, frame.calibration.table.origin, frame.calibration.table.positiveX,
                    frame.calibration.table.positiveY).all { it.identifier(128) } &&
                origin.captureClockDomainId == draft.capture.captureClockDomain &&
                origin.captureTimestampNs <= draft.capture.captureNs && origin.receivedElapsedNs <= draft.capture.receivedElapsedNs &&
                draft.expiresElapsedNs <= frame.calibration.deadlineElapsedNs &&
                detail.calibrationSupportIds.size in 5..16 && detail.planeSupportIds.size == 2 &&
                provenance.size == provenance.toSet().size && provenance.all { it.identifier(192) }
        }
        null -> false
    }
}

internal fun String.identifier(limit: Int) = isNotBlank() && length <= limit && none(Char::isISOControl)

private val IMAGE_RELATIONS = setOf(RelationKind.LEFT_OF, RelationKind.RIGHT_OF, RelationKind.ABOVE,
    RelationKind.BELOW, RelationKind.OVERLAPS)
