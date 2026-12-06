package com.beside.core.verification

import com.beside.core.evidence.*
import com.beside.core.goals.RequirementKind
import com.beside.core.scheduler.*
import com.beside.core.tasks.*
import com.beside.core.world_model.*

enum class VerificationOutcome { VERIFIED, CONTRADICTED, UNKNOWN }
enum class CueKind {
    ITEM_PHYSICAL_IDENTITY, DESTINATION_PHYSICAL_IDENTITY, HANDS_CLEAR, TOOLS_CLEAR,
    COMPLETE_ITEM_OUTLINE, OPENING, BASE, RIM, WITHIN_BOUNDARY, BELOW_RIM, INTERIOR_SUPPORT,
    EXCLUDES_HOVERING, EXCLUDES_EXTERIOR, EXCLUDES_BRIDGING, EXCLUDES_BEHIND,
    QUALITY_ADEQUATE, INFORMATIVE_VIEW, SCENE_CORRESPONDENCE, PHYSICAL_CONTINUITY,
    CURRENT_MAPPING, FINAL_PLACEMENT_CONSISTENCY,
    WRONG_CONTAINER, EXTERIOR, RIM_BRIDGING, HOVERING,
    IDENTITY_CONFLICT, HIDDEN_INTERVENTION, OBJECT_MOVED, OCCLUDED
}
enum class DependencyRole { CURRENT, HISTORICAL_CAPTURE, TRANSFORM_AT_CAPTURE, IDENTITY, CONTINUITY, CURRENT_TRANSFORM }
enum class CueOrigin { SYNTHETIC_ANNOTATION, NATIVE_OBSERVATION }
enum class MissingReason { ABSENT, UNAVAILABLE_PRODUCER, PROVENANCE, CLOCK, BARRIER, POLICY, DEPENDENCY,
    QUALITY, DIVERSITY, CONTINUITY, CONTRADICTION, CONTEXT, EXPIRED, COVERAGE, CAPACITY }
data class CueDependency(val evidence: EvidenceId, val role: DependencyRole)
data class UnresolvedCue(val kind: CueKind?, val reason: MissingReason)

/** No production producer implements physical cues. A fixture issuer is an explicit test capability. */
internal class SyntheticCueSource(val reference: String) {
    init { require(reference.isNotBlank()) }
    fun annotate(kind: CueKind, placement: Containment, capture: EvidenceCapture,
        dependencies: Collection<CueDependency>, expiresNs: Long, fromObservation: String? = null,
        resolves: CueKind? = null, alternativeDestination: BoundEntity? = null) = PhysicalCue(this, kind, placement, capture, dependencies,
            expiresNs, fromObservation, resolves, alternativeDestination)
}

class PhysicalCue internal constructor(internal val issuer: SyntheticCueSource, val kind: CueKind,
    val placement: Containment, val capture: EvidenceCapture, dependencies: Collection<CueDependency>,
    val expiresNs: Long, val fromObservation: String?, val resolves: CueKind?, val alternativeDestination: BoundEntity?) {
    val origin = CueOrigin.SYNTHETIC_ANNOTATION
    val producer = issuer.reference
    val dependencies = immutable(dependencies)
}

/** Values are finite fixture parameters, never installed by the production SessionBoundary. */
internal data class ExperimentalVerificationPolicy(val reference: String, val freshness: String,
    val clock: String, val expiresNs: Long, val maxCues: Int = 256,
    val allowHistoricalCapture: Boolean = true) {
    init { require(maxCues in 1..512 && expiresNs > 0) }
}

internal class ProvenPhysicalContradiction(val cue: PhysicalCue, evidence: Collection<EvidenceId>, val expiresNs: Long) {
    val evidence = immutable(evidence.distinct())
}

class VerificationDiagnostic internal constructor(val request: VerificationRequest?, val audit: FinalAuditRequest?,
    val outcome: VerificationOutcome, cues: Collection<PhysicalCue>, unresolved: Collection<UnresolvedCue>,
    val certificate: VerificationSeal?, val evaluatedNs: Long, val latencyNs: Long,
    val dependencyCheckNs: Long, provenContradictions: Collection<ProvenPhysicalContradiction> = emptyList()) {
    val cues = immutable(cues)
    val unresolved = immutable(unresolved.distinct())
    val observations = immutable(cues.map { it.capture }.distinct())
    val contradictions = immutable(cues.filter { it.kind in PhysicalVerifier.negative })
    internal val provenContradictions = immutable(provenContradictions)
    val nativePhysicalProducersAvailable = false
    fun schedulerRequirements(): List<Requirement> {
        val r = request ?: return emptyList()
        val diversity = Diversity(afterElapsedNs = r.delivery.completed.completedNs,
            captureClockDomain = r.delivery.completed.clockDomain, excludedObservations = r.excludedObservations)
        return immutable(unresolved.flatMap { missing ->
            listOf(r.step.postcondition.item, r.step.postcondition.destination).map { entity ->
                Requirement(entity.role, when(missing.kind) {
                    CueKind.ITEM_PHYSICAL_IDENTITY, CueKind.DESTINATION_PHYSICAL_IDENTITY -> Need.IDENTITY
                    else -> Need.UNSUPPORTED
                }, entity.id, diversity = diversity)
            }
        }.distinct())
    }
}

/** Private constructor: a caller's success flag cannot mint a certificate. */
class VerificationSeal private constructor(val request: VerificationRequest?, val audit: FinalAuditRequest?,
    val worldRevision: Long, val evaluatedNs: Long, val expiresNs: Long,
    cues: Collection<PhysicalCue>, internal val evaluator: PhysicalVerifier,
    scene: Map<WorldObjectId, EvidenceId>) {
    val cues = immutable(cues)
    val dependencies = immutable(cues.flatMap { it.dependencies }.distinct())
    val observations = immutable(cues.map { it.capture }.distinct())
    val outcome = VerificationOutcome.VERIFIED
    val sceneDependencies: Map<WorldObjectId, EvidenceId> = java.util.Collections.unmodifiableMap(LinkedHashMap(scene))
    internal fun applicable(world: WorldSnapshot, now: Long): Boolean =
        now >= evaluatedNs && now < expiresNs && sceneDependencies.all { (entity,id) ->
            world.objects[entity]?.currentGeometry?.record?.evidence?.id == id &&
                evaluator.currentDependency(id,world,now)
        } && evaluator.dependenciesValid(cues, world, now)
    companion object {
        internal fun evaluate(verifier: PhysicalVerifier, request: VerificationRequest?, audit: FinalAuditRequest?,
            cues: List<PhysicalCue>, world: WorldSnapshot, now: Long): VerificationDiagnostic =
            verifier.assess(request, audit, cues, world, now) { expiry ->
                VerificationSeal(request, audit, world.revision, now, expiry, cues, verifier,
                    cues.flatMap { listOf(it.placement.item.id,it.placement.destination.id) }.distinct()
                        .associateWith { world.objects.getValue(it).currentGeometry!!.record.evidence.id })
            }
    }
}

/** Pure bounded metadata evaluation; never calls workers, changes world state or advances a task. */
internal class PhysicalVerifier(private val policy: ExperimentalVerificationPolicy? = null,
    private val source: SyntheticCueSource? = null) {
    fun evaluate(request: VerificationRequest, active: VerificationRequest?, cues: List<PhysicalCue>,
        world: WorldSnapshot, now: Long): VerificationDiagnostic {
        if (request !== active) return rejected(request, null, now, MissingReason.CONTEXT)
        return VerificationSeal.evaluate(this, request, null, cues, world, now)
    }
    fun audit(request: FinalAuditRequest, active: FinalAuditRequest?, cues: List<PhysicalCue>,
        world: WorldSnapshot, now: Long): VerificationDiagnostic {
        if (request !== active) return rejected(null, request, now, MissingReason.CONTEXT)
        return VerificationSeal.evaluate(this, null, request, cues, world, now)
    }
    fun result(d: VerificationDiagnostic): VerificationResult {
        val r = requireNotNull(d.request)
        val seal = d.certificate
        return if (d.outcome == VerificationOutcome.VERIFIED && seal != null)
            VerificationResult.Verified(r, r.policy, r.step.postcondition,
                r.step.completion.filter { it.kind != RequirementKind.FINAL_COHERENT_COVERAGE }.map {
                    PredicateCoverage(it, seal.dependencies.filter { dep -> dep.role == DependencyRole.CURRENT }
                        .map { dep -> dep.evidence }.distinct())
                }, seal.expiresNs, true, seal)
        else VerificationResult.Unresolved(r, if (d.outcome == VerificationOutcome.CONTRADICTED)
            TaskFailure.CONTRADICTION else TaskFailure.UNOBSERVABLE)
    }
    fun auditResult(d: VerificationDiagnostic): FinalAuditResult {
        val r = requireNotNull(d.audit)
        val seal = d.certificate
        return if (seal != null && d.outcome == VerificationOutcome.VERIFIED)
            FinalAuditResult.Verified(r, r.policy, r.mandatory.map { requirement ->
                PredicateCoverage(requirement, seal.cues.filter { it.placement.item.role == requirement.subject }
                    .flatMap { it.dependencies }.filter { it.role == DependencyRole.CURRENT }
                    .map { it.evidence }.distinct())
            }, true, seal)
        else FinalAuditResult.Unresolved(r, TaskFailure.UNOBSERVABLE)
    }
    private fun rejected(r: VerificationRequest?, a: FinalAuditRequest?, now: Long, reason: MissingReason) =
        VerificationDiagnostic(r, a, VerificationOutcome.UNKNOWN, emptyList(), listOf(UnresolvedCue(null, reason)),
            null, now, 0, 0)

    internal fun assess(r: VerificationRequest?, audit: FinalAuditRequest?, input: List<PhysicalCue>,
        world: WorldSnapshot, now: Long, seal: (Long) -> VerificationSeal): VerificationDiagnostic {
        val start = System.nanoTime()
        val p = policy ?: return rejected(r, audit, now, MissingReason.POLICY)
        val context = r?.context ?: audit!!.context
        val barrier = r?.delivery?.completed ?: audit!!.after
        val until = r?.expiresNs ?: audit!!.expiresNs
        val reference = r?.policy ?: audit!!.policy
        if (source == null) return rejected(r, audit, now, MissingReason.UNAVAILABLE_PRODUCER)
        if (reference != p.reference || listOf(p.reference,p.freshness,p.clock).any { it.isBlank() || it == "unresolved" } ||
            barrier.clockDomain != p.clock) return rejected(r,audit,now,MissingReason.POLICY)
        if (world.evaluatedElapsedNs != now || now < barrier.completedNs || now >= minOf(until,p.expiresNs) ||
            world.revision < (r?.worldRevision ?: audit!!.worldRevision) ||
            r != null && r.delivery.identity.context != context) return rejected(r,audit,now,MissingReason.CONTEXT)
        if (world.capacityExhausted || input.size > p.maxCues) return rejected(r,audit,now,MissingReason.CAPACITY)
        val cues = immutable(input)
        val missing = arrayListOf<UnresolvedCue>()
        val excluded = r?.excludedObservations ?: audit!!.placements.flatMap { c ->
            c.observations.map { it.observationId } + c.request.excludedObservations }
        val placements = r?.let { listOf(it.step.postcondition) } ?: audit!!.placements.map { it.request.step.postcondition }
        val dependencyStart = System.nanoTime()
        for (cue in cues) {
            val c = cue.capture
            val problem = when {
                cue.issuer !== source || cue.placement !in placements || c.token != context.token -> MissingReason.PROVENANCE
                c.captureClockDomain != p.clock || c.captureNs < 0 || c.captureNs > c.receivedElapsedNs ||
                    c.receivedElapsedNs > now -> MissingReason.CLOCK
                c.captureNs <= barrier.completedNs || c.observationId in excluded -> MissingReason.BARRIER
                cue.expiresNs <= now -> MissingReason.EXPIRED
                !cueValid(cue, world, now, cues) -> MissingReason.DEPENDENCY
                else -> null
            }
            if (problem != null) missing += UnresolvedCue(cue.kind,problem)
        }
        if (cues.groupBy { it.capture.observationId }.values.any { group -> group.map { it.capture }.distinct().size != 1 })
            missing += UnresolvedCue(null,MissingReason.PROVENANCE)
        val dependencyNs = System.nanoTime() - dependencyStart
        val validInput = missing.isEmpty()
        val proven = arrayListOf<ProvenPhysicalContradiction>()
        for (placement in placements) {
            val own = cues.filter { it.placement == placement }
            val groups = own.groupBy { it.capture.observationId }
            val current = groups.values.maxByOrNull { it.first().capture.captureNs }.orEmpty()
            val kinds = current.map { it.kind }.toSet()
            if (current.any { c -> c.dependencies.any { it.role in historical } })
                missing += UnresolvedCue(null,MissingReason.DEPENDENCY)
            val required = if (audit == null) physical else auditCues
            for (kind in required) if (kind !in kinds) missing += UnresolvedCue(kind,MissingReason.ABSENT)
            if (own.any { it.kind in uncertain }) missing += UnresolvedCue(null,MissingReason.CONTINUITY)
            val conflict = negative.any { it in kinds && opposite.getValue(it) in kinds }
            if (conflict) missing += UnresolvedCue(null,MissingReason.CONTRADICTION)
            if (!conflict && identity.all { it in kinds } && CueKind.QUALITY_ADEQUATE in kinds &&
                kinds.any { it in negative } && CueKind.CURRENT_MAPPING in kinds &&
                CueKind.SCENE_CORRESPONDENCE in kinds &&
                setOf(CueKind.COMPLETE_ITEM_OUTLINE,CueKind.OPENING,CueKind.BASE,CueKind.RIM).all { it in kinds }) {
                val evidence = current.flatMap { cue -> cue.dependencies.map { it.evidence } } +
                    listOf(placement.item, placement.destination).mapNotNull {
                        world.objects[it.id]?.currentGeometry?.record?.evidence?.id
                    }
                val expiry = minOf(until, p.expiresNs, current.minOf { it.expiresNs })
                proven.addAll(current.filter { it.kind in negative }.map {
                    ProvenPhysicalContradiction(it, evidence, expiry)
                })
            }
            if (audit == null) {
                val changed = current.filter { it.kind == CueKind.INFORMATIVE_VIEW }
                if (changed.none { edge ->
                    val previous = groups[edge.fromObservation].orEmpty()
                    previous.isNotEmpty() && previous.first().capture.captureNs < edge.capture.captureNs &&
                        edge.resolves in ambiguousDimensions &&
                        previous.any { it.kind == CueKind.QUALITY_ADEQUATE } &&
                        current.any { it.kind == CueKind.PHYSICAL_CONTINUITY && it.fromObservation == edge.fromObservation } &&
                        current.any { it.kind == CueKind.SCENE_CORRESPONDENCE && it.fromObservation == edge.fromObservation }
                }) missing += UnresolvedCue(CueKind.INFORMATIVE_VIEW,MissingReason.DIVERSITY)
            } else {
                val earlier = audit.placements.singleOrNull { it.request.step.postcondition == placement }
                val proof = earlier?.verificationSeal
                if (proof == null || !proof.applicable(world,now) ||
                    earlier.request.context.goal != context.goal || earlier.request.context.token != context.token ||
                    earlier.sceneDependencies != listOf(placement.item,placement.destination).mapNotNull {
                        world.objects[it.id]?.currentGeometry?.record?.evidence?.id } ||
                    own.none { it.kind == CueKind.PHYSICAL_CONTINUITY && it.fromObservation in
                        proof.observations.map { c -> c.observationId } }) missing += UnresolvedCue(null,MissingReason.CONTINUITY)
            }
        }
        if (audit != null && (placements.size !in setOf(2,6) || placements.distinct().size != placements.size ||
                audit.mandatory.map { it.subject }.toSet() != placements.map { it.item.role }.toSet() ||
                cues.map { it.capture.observationId }.distinct().size != 1)) missing += UnresolvedCue(null,MissingReason.COVERAGE)
        val outcome = when {
            !validInput -> VerificationOutcome.UNKNOWN
            proven.isNotEmpty() && missing.none { it.reason in setOf(MissingReason.CONTINUITY,MissingReason.DEPENDENCY) } -> VerificationOutcome.CONTRADICTED
            missing.isEmpty() -> VerificationOutcome.VERIFIED
            else -> VerificationOutcome.UNKNOWN
        }
        val expiry = minOf(until,p.expiresNs,cues.minOfOrNull { it.expiresNs } ?: now,
            cues.flatMap { it.dependencies }.filter { it.role !in historical }.minOfOrNull {
                records(world)[it.evidence]?.expiresElapsedNs ?: now } ?: now,
            placements.flatMap { listOf(it.item,it.destination) }.minOfOrNull {
                world.objects[it.id]?.currentGeometry?.record?.expiresElapsedNs ?: now } ?: now)
        return VerificationDiagnostic(r,audit,outcome,cues,missing,
            if (outcome == VerificationOutcome.VERIFIED && expiry > now) seal(expiry) else null,
            now,System.nanoTime()-start,dependencyNs,
            proven.takeIf { outcome == VerificationOutcome.CONTRADICTED }.orEmpty())
    }

    internal fun dependenciesValid(cues: List<PhysicalCue>, world: WorldSnapshot, now: Long): Boolean =
        !world.capacityExhausted && policy != null && now < policy.expiresNs &&
            cues.all { it.issuer === source && it.expiresNs > now && cueValid(it,world,now,cues) }

    internal fun currentDependency(id: EvidenceId, world: WorldSnapshot, now: Long): Boolean =
        policy != null && (records(world)[id]?.expiresElapsedNs ?: now) > now &&
            RequirementAnalyzer.supported(id,world,id.token,policy.freshness)

    private fun cueValid(cue: PhysicalCue, world: WorldSnapshot, now: Long, cues: List<PhysicalCue>): Boolean {
        val p = policy ?: return false
        if (cue.dependencies.size !in 1..64 || cue.dependencies.distinct().size != cue.dependencies.size) return false
        val records = records(world)
        val placement = cue.placement
        if (cue.kind == CueKind.WRONG_CONTAINER) {
            val alternative = cue.alternativeDestination ?: return false
            val obj = world.objects[alternative.id] ?: return false
            if (alternative.id == placement.destination.id || alternative.id == placement.item.id ||
                alternative.id.session != placement.item.id.session || obj.identity == IdentityStatus.AMBIGUOUS ||
                obj.text.none { candidate -> (candidate.record.evidence.value as? EvidenceValue.Text)?.text == alternative.role.label &&
                    cue.dependencies.any { it.evidence == candidate.record.evidence.id && it.role !in historical } }) return false
        }
        if (cue.dependencies.any { it.evidence.observationId == cue.capture.observationId &&
                records[it.evidence]?.evidence?.capture != cue.capture }) return false
        if (listOf(placement.item,placement.destination).any { b ->
                val obj = world.objects[b.id]
                obj == null || obj.identity == IdentityStatus.AMBIGUOUS || obj.currentGeometry == null ||
                    !currentDependency(obj.currentGeometry.record.evidence.id,world,now) ||
                    obj.visibility != com.beside.core.tracking.TrackVisibility.VISIBLE ||
                    obj.text.none { (it.record.evidence.value as? EvidenceValue.Text)?.text == b.role.label &&
                        currentDependency(it.record.evidence.id,world,now) } ||
                    world.objects.values.any { other -> other.id != b.id && other.text.any {
                        (it.record.evidence.value as? EvidenceValue.Text)?.text == b.role.label &&
                            currentDependency(it.record.evidence.id,world,now)
                    } } ||
                    cue.dependencies.none { it.evidence in obj.evidence && it.evidence.observationId == cue.capture.observationId }
            }) return false
        fun valid(dep: CueDependency, path: Set<EvidenceId>): Boolean {
            val id = dep.evidence
            val record = records[id] ?: return false
            val a = world.assessments[id] ?: return false
            if (id in path || path.size >= 64 || id.token != cue.capture.token || a.policy != p.freshness ||
                a.contradictions.isNotEmpty() || record.evidence.capture.captureClockDomain != p.clock ||
                record.evidence.observationQuality?.findings?.isNotEmpty() == true ||
                record.evidence.capture.captureNs > cue.capture.captureNs) return false
            val historicalUse = dep.role in historical
            if (historicalUse) {
                if (!p.allowHistoricalCapture || record.expiresElapsedNs <= record.evidence.capture.captureNs ||
                    a.applicability == Applicability.CONTRADICTED ||
                    a.applicability == Applicability.UNKNOWN ||
                    a.applicability == Applicability.INVALIDATED && a.reasons.isEmpty() ||
                    a.reasons.any { it != InvalidationReason.CAMERA_MOVED } ||
                    cues.none { it.kind == CueKind.PHYSICAL_CONTINUITY && it.placement == placement &&
                        it.fromObservation == record.evidence.capture.observationId &&
                        it.capture.captureNs > record.evidence.capture.captureNs &&
                        it.dependencies.all { d -> d.role !in historical } }) return false
            } else if (a.applicability != Applicability.CURRENT || record.expiresElapsedNs <= now) return false
            return a.supports.all { valid(CueDependency(it, dep.role),path + id) }
        }
        return cue.dependencies.all { valid(it,emptySet()) }
    }
    companion object {
        val identity = setOf(CueKind.ITEM_PHYSICAL_IDENTITY,CueKind.DESTINATION_PHYSICAL_IDENTITY)
        val negative = setOf(CueKind.WRONG_CONTAINER,CueKind.EXTERIOR,CueKind.RIM_BRIDGING,CueKind.HOVERING)
        val opposite = mapOf(CueKind.WRONG_CONTAINER to CueKind.WITHIN_BOUNDARY,
            CueKind.EXTERIOR to CueKind.EXCLUDES_EXTERIOR,CueKind.RIM_BRIDGING to CueKind.EXCLUDES_BRIDGING,
            CueKind.HOVERING to CueKind.EXCLUDES_HOVERING)
        val uncertain = setOf(CueKind.IDENTITY_CONFLICT,CueKind.HIDDEN_INTERVENTION,CueKind.OBJECT_MOVED,CueKind.OCCLUDED)
        val historical = setOf(DependencyRole.HISTORICAL_CAPTURE,DependencyRole.TRANSFORM_AT_CAPTURE)
        val ambiguousDimensions = setOf(CueKind.BELOW_RIM,CueKind.INTERIOR_SUPPORT,CueKind.EXCLUDES_HOVERING,
            CueKind.EXCLUDES_BRIDGING,CueKind.EXCLUDES_BEHIND)
        val physical = CueKind.entries.takeWhile { it != CueKind.FINAL_PLACEMENT_CONSISTENCY }.toSet()
        val auditCues = identity + setOf(CueKind.QUALITY_ADEQUATE,CueKind.FINAL_PLACEMENT_CONSISTENCY,
            CueKind.PHYSICAL_CONTINUITY,CueKind.SCENE_CORRESPONDENCE,CueKind.CURRENT_MAPPING,
            CueKind.HANDS_CLEAR,CueKind.TOOLS_CLEAR)
        fun records(world: WorldSnapshot): Map<EvidenceId,EvidenceRecord> = world.evidenceRecords + world.objects.values.flatMap {
            it.classes + it.text + listOfNotNull(it.currentGeometry,it.lastSeenGeometry)
        }.associate { it.record.evidence.id to it.record }
    }
}
