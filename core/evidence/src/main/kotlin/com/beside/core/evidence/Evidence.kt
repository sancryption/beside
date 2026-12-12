package com.beside.core.evidence

import com.beside.core.detection.ImageBox
import com.beside.core.ocr.OcrUncertainty
import com.beside.core.ocr.PixelRegion
import com.beside.core.quality.LumaMetrics
import com.beside.core.quality.QualityFinding
import com.beside.core.safety.CaptureToken
import com.beside.core.spatial.CalibrationSource
import com.beside.core.spatial.SpatialUncertainty
import com.beside.core.tracking.TrackId
import com.beside.core.tracking.TrackLifecycle
import com.beside.core.tracking.TrackUncertainty
import java.time.Instant
import java.util.Collections

const val EVIDENCE_SCHEMA = "0.2.0-draft"

internal fun <T> immutable(items: Collection<T>): List<T> =
    Collections.unmodifiableList(ArrayList(items))

data class EvidenceSession(val processNamespace: String, val number: Long) {
    constructor(token: CaptureToken) : this(token.processNamespace, token.session)
}

data class EvidenceCapture(
    val token: CaptureToken,
    val observationId: String,
    val captureNs: Long,
    val captureClockDomain: String,
    val receivedElapsedNs: Long,
    val receivedUtc: Instant?,
)

data class RevisionRef(val id: String, val revision: Long)
data class EvidenceContext(val goal: RevisionRef? = null, val task: RevisionRef? = null)

enum class EvidenceProducer { DETECTOR, OCR, TRACKER, SPATIAL }
data class EvidenceSource(
    val producer: EvidenceProducer,
    val provider: String,
    val modelId: String?,
    val modelVersion: String?,
    val policyVersion: String,
)

enum class EvidencePredicate { CLASS, LABEL_TEXT, BBOX, VISIBLE, RELATION, TRACK_STATE }
enum class EpistemicStatus { OBSERVED_CURRENT, OBSERVED_STALE, INFERRED, CONTRADICTED, UNKNOWN, EXPIRED }
enum class PrivacyClass { SESSION }
enum class ScoreScale { YOLOX_OBJECTNESS_TIMES_CLASS, NANODET_CLASS, ML_KIT_CONFIDENCE, YOLOE_CLASS }
data class RawScore(val value: Double, val scale: ScoreScale)
enum class Eligibility { UNKNOWN, INVALIDATED, EXPIRED, MISSING }

enum class SubjectKind { DETECTION_CANDIDATE, OCR_LINE, TRACK }
data class EvidenceSubject(val observationId: String, val kind: SubjectKind, val localId: String)
data class EvidenceId(
    val token: CaptureToken,
    val observationId: String,
    val producer: EvidenceProducer,
    val producerKey: String,
    val predicate: EvidencePredicate,
)

enum class RelationKind { LEFT_OF, RIGHT_OF, ABOVE, BELOW, OVERLAPS, LOWER_TABLE_X, HIGHER_TABLE_X, LOWER_TABLE_Y, HIGHER_TABLE_Y }
sealed interface EvidenceValue {
    data class Text(val text: String) : EvidenceValue {
        override fun toString() = "Text(REDACTED)"
    }
    data class Box(val box: ImageBox) : EvidenceValue
    data class TrackState(val lifecycle: TrackLifecycle) : EvidenceValue
    data object Visible : EvidenceValue
    data class Relation(val kind: RelationKind, val reference: EvidenceSubject) : EvidenceValue
}

sealed interface EvidenceFrame {
    data class Image(val observationId: String) : EvidenceFrame
    data class Table(val calibration: CalibrationSource) : EvidenceFrame
}

class QualitySnapshot(metrics: LumaMetrics?, findings: Collection<QualityFinding>, val policyVersion: String) {
    val metrics = metrics
    val findings = immutable(findings.distinct().sorted())

    override fun equals(other: Any?) = other is QualitySnapshot && metrics == other.metrics &&
        findings == other.findings && policyVersion == other.policyVersion
    override fun hashCode() = listOf(metrics, findings, policyVersion).hashCode()
}

sealed interface EvidenceDetail {
    @ConsistentCopyVisibility
    data class Tracking internal constructor(
        val track: TrackId,
        val lifecycle: TrackLifecycle,
        val uncertainty: List<TrackUncertainty>,
    ) : EvidenceDetail
    @ConsistentCopyVisibility
    data class TextRegion internal constructor(
        val roi: PixelRegion,
        val box: ImageBox?,
        val candidateObjects: List<EvidenceSubject>,
        val uncertainty: List<OcrUncertainty>,
    ) : EvidenceDetail
    @ConsistentCopyVisibility
    data class Geometry internal constructor(
        val uncertainty: List<SpatialUncertainty>,
        val calibrationSupportIds: List<String> = emptyList(),
        val planeSupportIds: List<String> = emptyList(),
    ) : EvidenceDetail
}

/** Input to admission. Only the ledger creates the timestamp and commit sequence. */
@ConsistentCopyVisibility
data class EvidenceDraft internal constructor(
    val id: EvidenceId,
    val capture: EvidenceCapture,
    val subject: EvidenceSubject,
    val source: EvidenceSource,
    val value: EvidenceValue?,
    val epistemicStatus: EpistemicStatus,
    val expiresElapsedNs: Long,
    val producedElapsedNs: Long? = null,
    val frame: EvidenceFrame? = null,
    val observationQuality: QualitySnapshot? = null,
    val rawScore: RawScore? = null,
    val detail: EvidenceDetail? = null,
    val supports: List<EvidenceId> = emptyList(),
    val contradicts: List<EvidenceId> = emptyList(),
    val context: EvidenceContext = EvidenceContext(),
    val privacy: PrivacyClass = PrivacyClass.SESSION,
    val schemaVersion: String = EVIDENCE_SCHEMA,
) {
    internal fun snapshot() = copy(
        supports = immutable(supports),
        contradicts = immutable(contradicts),
        detail = when (val details = detail) {
            is EvidenceDetail.Tracking -> details.copy(uncertainty = immutable(details.uncertainty))
            is EvidenceDetail.TextRegion -> details.copy(candidateObjects = immutable(details.candidateObjects),
                uncertainty = immutable(details.uncertainty))
            is EvidenceDetail.Geometry -> details.copy(uncertainty = immutable(details.uncertainty),
                calibrationSupportIds = immutable(details.calibrationSupportIds),
                planeSupportIds = immutable(details.planeSupportIds))
            null -> null
        },
    )
}

@ConsistentCopyVisibility
data class EvidenceRecord internal constructor(
    val evidence: EvidenceDraft,
    val admittedElapsedNs: Long,
    val expiresElapsedNs: Long,
    val commitSequence: Long,
    val freshnessAtAdmission: Eligibility,
)
