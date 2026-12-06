package com.beside.core.scheduler

import com.beside.core.evidence.*
import com.beside.core.goals.*
import com.beside.core.ocr.PixelRegion
import com.beside.core.safety.CaptureToken
import com.beside.core.world_model.*

enum class Operation { DETECT, OCR_ROI, TRACK, SPATIAL }
enum class Need { CLASS, GEOMETRY, TEXT, CONTINUITY, IMAGE_RELATION, TABLE_RELATION, IDENTITY, UNSUPPORTED,
    PHYSICAL_CONTAINMENT, INFORMATIVE_VIEW, PHYSICAL_CONTINUITY, CAPTURE_QUALITY, FINAL_OVERVIEW }
enum class Deficiency { SUFFICIENT, MISSING, UNKNOWN, STALE, EXPIRED, INVALIDATED, CONTRADICTED,
    AMBIGUOUS_IDENTITY, TRANSFORM, QUALITY, UNACQUIRABLE }
enum class Blocker { CONTEXT, POLICY, CONSENT, EXPIRED, CAPACITY, RESOURCE, FRAME, QUALITY, ROI,
    DEPENDENCY, UNSUPPORTED, BUDGET, DUPLICATE, SUFFICIENT, DIVERSITY, QUEUE, CANCELLED }
enum class JobState { PENDING, RESERVED, DISPATCHED, RUNNING, COMPLETED, CANCELLED, EXPIRED, SUPERSEDED, FAILED }
enum class ResourceOrigin { OBSERVED, SIMULATED }

data class SchedulerResources(val detectorAvailable: Boolean, val ocrAvailable: Boolean,
    val nativeReservations: Int, val pressure: Boolean?, val ledgerAvailable: Boolean,
    val origin: ResourceOrigin, val processingLatencyNs: Long? = null,
    val batteryRestricted: Boolean? = null, val thermalRestricted: Boolean? = null) {
    init { require(nativeReservations >= 0 && (processingLatencyNs == null || processingLatencyNs >= 0)) }
}

/** Metadata only. Never contains or owns native pixels. ROIs are authorized for this exact observation. */
class SchedulerFrame(val capture: EvidenceCapture, val qualityEligible: Boolean,
    val expiresNs: Long, rois: Map<EntityRole, PixelRegion> = emptyMap(),
    detectorDependencies: Collection<EvidenceId> = emptyList()) {
    init {
        require(capture.observationId.isNotBlank() && capture.captureClockDomain.isNotBlank() &&
            capture.captureNs >= 0 && capture.receivedElapsedNs >= 0 && expiresNs > capture.receivedElapsedNs)
        require(rois.size <= 128 && detectorDependencies.size <= 128 &&
            rois.values.all { it.left >= 0 && it.top >= 0 && it.right > it.left && it.bottom > it.top })
    }
    val rois: Map<EntityRole, PixelRegion> = java.util.Collections.unmodifiableMap(LinkedHashMap(rois))
    val detectorDependencies = immutable(detectorDependencies)
}

data class Diversity(val afterElapsedNs: Long? = null, val excludedObservation: String? = null,
    val captureClockDomain: String? = null, val excludedObservations: List<String> = emptyList()) {
    internal fun permits(capture: EvidenceCapture): Boolean =
        capture.observationId != excludedObservation && capture.observationId !in excludedObservations &&
            (afterElapsedNs == null || if (captureClockDomain == null) capture.receivedElapsedNs > afterElapsedNs
            else capture.captureClockDomain == captureClockDomain && capture.captureNs > afterElapsedNs &&
                capture.captureNs <= capture.receivedElapsedNs)
}
data class Requirement(val role: EntityRole, val need: Need, val entity: WorldObjectId? = null,
    val expectedText: String? = null, val diversity: Diversity = Diversity())
sealed interface FutureRequirementSource {
    data class TaskStep(val reference: RevisionRef, val step: com.beside.core.tasks.StepId? = null,
        val attempt: Long? = null) : FutureRequirementSource
    data class Verification(val reference: RevisionRef) : FutureRequirementSource
}

data class UtilityTerms(val resolution: Double, val goalRelevance: Double, val verificationRelevance: Double,
    val urgency: Double, val latency: Double, val energy: Double, val privacy: Double,
    val cloud: Double, val redundancy: Double) {
    fun score(): Double? {
        val terms = listOf(resolution, goalRelevance, verificationRelevance, urgency,
            latency, energy, privacy, cloud, redundancy)
        if (terms.any { !it.isFinite() || it !in 0.0..1.0 }) return null
        val denominator = latency + energy + privacy + cloud + redundancy
        if (denominator == 0.0) return null
        return (resolution * goalRelevance * verificationRelevance * urgency / denominator).takeIf { it.isFinite() }
    }
}

/** No default numerical policy. Only the serialized owner can install reviewed policies. */
internal interface SchedulerPolicy {
    val reference: String
    val budget: BudgetPolicy
    val maxPending: Int
    val maxInFlight: Int
    val starvationNs: Long
    val freshnessReference: String
    fun terms(operation: Operation, requirement: Requirement): UtilityTerms?
}

data class RequirementAssessment(val requirement: Requirement, val deficiency: Deficiency,
    val dependencies: List<EvidenceId>, val operation: Operation?, val blocker: Blocker? = null)

internal object RequirementAnalyzer {
    internal fun supported(id: EvidenceId, world: WorldSnapshot, token: CaptureToken,
        freshnessReference: String, path: Set<EvidenceId> = emptySet()): Boolean {
        if (id in path) return false
        val a = world.assessments[id] ?: return false
        return id.token == token && a.evidenceId == id && a.applicability == Applicability.CURRENT &&
            a.policy == freshnessReference && a.contradictions.isEmpty() &&
            a.supports.all { supported(it,world,token,freshnessReference,path + id) }
    }

    fun assess(r: Requirement, world: WorldSnapshot, token: CaptureToken, policy: SchedulerPolicy): RequirementAssessment {
        fun result(d: Deficiency, ids: List<EvidenceId> = emptyList(), b: Blocker? = null) =
            RequirementAssessment(r, d, immutable(ids), when(r.need) {
                Need.CLASS, Need.GEOMETRY -> Operation.DETECT
                Need.TEXT -> Operation.OCR_ROI
                Need.CONTINUITY -> Operation.TRACK
                Need.IMAGE_RELATION -> Operation.SPATIAL
                else -> null
            }, b)
        if (r.need == Need.TABLE_RELATION) return result(Deficiency.TRANSFORM, b = Blocker.UNSUPPORTED)
        if (r.need == Need.IDENTITY) return result(Deficiency.AMBIGUOUS_IDENTITY, b = Blocker.UNSUPPORTED)
        if (r.need == Need.UNSUPPORTED) return result(Deficiency.UNACQUIRABLE, b = Blocker.UNSUPPORTED)
        val obj = r.entity?.let(world.objects::get) ?: return result(Deficiency.MISSING)
        if (obj.id.session != EvidenceSession(token)) return result(Deficiency.UNKNOWN, b = Blocker.CONTEXT)
        if (obj.identity == IdentityStatus.AMBIGUOUS) return result(Deficiency.AMBIGUOUS_IDENTITY, b = Blocker.UNSUPPORTED)
        val predicate = when(r.need) {
            Need.CLASS -> EvidencePredicate.CLASS
            Need.GEOMETRY -> EvidencePredicate.BBOX
            Need.TEXT -> EvidencePredicate.LABEL_TEXT
            Need.CONTINUITY -> EvidencePredicate.VISIBLE
            Need.IMAGE_RELATION -> EvidencePredicate.RELATION
            else -> return result(Deficiency.UNACQUIRABLE, b = Blocker.UNSUPPORTED)
        }
        // Historical boxes may remain CURRENT under a freshness policy even after track loss.
        // Only the world model's current geometry can suppress a new location observation.
        val candidates = if (r.need == Need.GEOMETRY)
            listOfNotNull(obj.currentGeometry?.record?.evidence?.id)
        else obj.evidence.filter { it.predicate == predicate }
        if (candidates.isEmpty()) return result(Deficiency.MISSING)
        val applicable = candidates.filter { id ->
            val a = world.assessments[id]
            id.token == token && a != null && a.policy == policy.freshnessReference &&
                (r.expectedText == null || (a.value as? EvidenceValue.Text)?.text == r.expectedText) &&
                id.observationId != r.diversity.excludedObservation && id.observationId !in r.diversity.excludedObservations &&
                // Capture timestamp is not present on assessment: conservatively reacquire for temporal diversity.
                r.diversity.afterElapsedNs == null
        }
        val states = candidates.mapNotNull { world.assessments[it]?.applicability }
        if (Applicability.CONTRADICTED !in states && applicable.any { supported(it,world,token,policy.freshnessReference) })
            return result(Deficiency.SUFFICIENT, applicable)
        val d = when {
            Applicability.CONTRADICTED in states -> Deficiency.CONTRADICTED
            Applicability.INVALIDATED in states -> Deficiency.INVALIDATED
            Applicability.EXPIRED in states -> Deficiency.EXPIRED
            Applicability.STALE in states -> Deficiency.STALE
            else -> Deficiency.UNKNOWN
        }
        return result(d, candidates)
    }
}
