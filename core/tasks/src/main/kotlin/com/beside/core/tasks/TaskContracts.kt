package com.beside.core.tasks

import com.beside.core.evidence.*
import com.beside.core.goals.*
import com.beside.core.safety.CaptureToken
import com.beside.core.scheduler.Requirement
import com.beside.core.world_model.WorldObjectId
import com.beside.core.world_model.WorldSnapshot

enum class TaskState {
    GOAL_VALIDATION, EVIDENCE_ACQUISITION, CLARIFICATION, DECISION_READY, AWAITING_AUTHORIZATION,
    AWAITING_DELIVERY, RE_OBSERVATION, VERIFICATION, STEP_COMPLETE, RECOVERY, UNKNOWN,
    ABSTAIN, SUSPENDED, FINAL_AUDIT, COMPLETED, CANCELLED, TERMINATED
}

enum class TaskFailure {
    POLICY_UNRESOLVED, INVALID_GOAL, MISSING_EVIDENCE, EXPIRED_EVIDENCE, CONTRADICTION,
    POOR_QUALITY, OCCLUDED, AMBIGUOUS_IDENTITY, TRACK_LOST, CAMERA_MOVED, SPATIAL_INVALID,
    WRONG_ITEM, WRONG_DESTINATION, UNKNOWN_DELIVERY, UNOBSERVABLE, RESOURCE_EXHAUSTED,
    PERMISSION_LOST, CONSENT_REVOKED, VERIFICATION_FAILED, TIMEOUT, RETRY_EXHAUSTED,
    AUTHORIZATION_DENIED, CANCELLED, SENSOR_FAULT
}

enum class Recovery { REACQUIRE, CLARIFY, REOBSERVE_OUTCOME, SUSPEND, ABSTAIN }

internal fun recoveryFor(failure: TaskFailure): Recovery = when (failure) {
    TaskFailure.MISSING_EVIDENCE, TaskFailure.EXPIRED_EVIDENCE, TaskFailure.POOR_QUALITY,
    TaskFailure.OCCLUDED, TaskFailure.TRACK_LOST, TaskFailure.CAMERA_MOVED,
    TaskFailure.SPATIAL_INVALID -> Recovery.REACQUIRE
    TaskFailure.AMBIGUOUS_IDENTITY, TaskFailure.CONTRADICTION -> Recovery.CLARIFY
    TaskFailure.WRONG_ITEM, TaskFailure.WRONG_DESTINATION, TaskFailure.UNKNOWN_DELIVERY,
    TaskFailure.UNOBSERVABLE, TaskFailure.VERIFICATION_FAILED, TaskFailure.TIMEOUT -> Recovery.REOBSERVE_OUTCOME
    TaskFailure.PERMISSION_LOST, TaskFailure.CONSENT_REVOKED, TaskFailure.SENSOR_FAULT -> Recovery.SUSPEND
    else -> Recovery.ABSTAIN
}

enum class Decision { WAIT, ACQUIRE, CLARIFY, PREPARE_INSTRUCTION, REQUEST_AUTHORIZATION,
    AWAIT_DELIVERY, REOBSERVE, VERIFY, ADVANCE, RECOVER, UNKNOWN, ABSTAIN, AUDIT, COMPLETE }
enum class DeliveryPhase {
    NONE, AUTHORIZED, ACCEPTED, START_COMMITTED, STARTED, COMPLETED, FAILED,
    INTERRUPTED, CANCELLED_BEFORE_START, UNKNOWN
}
enum class AttemptKind { PHYSICAL, ACQUISITION, VERIFICATION, RECOVERY, DELIVERY_QUERY, FINAL_AUDIT }
enum class Precondition { ACTIVE_GOAL, UNIQUE_PHYSICAL_IDENTITY, CURRENT_VISIBILITY, CURRENT_GEOMETRY,
    SCENE_AND_SELECTION, CAPTURE_QUALITY, REQUIRED_TRANSFORMS, CATEGORY_AND_MAPPING, SAFETY }
enum class Action { PLACE }
enum class AcquisitionPurpose { PRECONDITIONS, POST_DELIVERY, RECOVERY, FINAL_OVERVIEW }
enum class ExpectedObservation { HANDS_CLEAR, INFORMATIVE_CHANGED_VIEW, CURRENT_IDENTITIES, COHERENT_OVERVIEW }

data class BoundEntity(val role: EntityRole, val id: WorldObjectId)
data class Containment(val item: BoundEntity, val destination: BoundEntity)
data class ObservationPolicy(val distinctViews: Int, val informativeChangedView: Boolean,
    val strictlyAfterDelivery: Boolean)
data class TaskPolicyRefs(val timeout: String, val retry: String, val recovery: String,
    val verification: String, val safety: String, val freshness: String, val observationClock: String)

data class StepId(val ordinal: Int)
data class TaskContext(val token: CaptureToken, val goal: RevisionRef, val task: RevisionRef,
    val step: StepId, val attempt: Long, val consent: ConsentContext)

class TaskStep internal constructor(val id: StepId, val previous: StepId?, val postcondition: Containment,
    val policies: TaskPolicyRefs, requirements: Collection<GoalRequirement>,
    completion: Collection<GoalRequirement>, dependencies: Collection<EvidenceId>) {
    val action = Action.PLACE
    val hardEvidence = immutable(requirements)
    val completion = immutable(completion)
    val supportingDependencies = immutable(dependencies)
    val preconditions = immutable(Precondition.entries.filter {
        it != Precondition.CATEGORY_AND_MAPPING || requirements.any { r -> r.kind == RequirementKind.CATEGORY_TEXT }
    })
    val expected = immutable(listOf(ExpectedObservation.HANDS_CLEAR, ExpectedObservation.INFORMATIVE_CHANGED_VIEW,
        ExpectedObservation.CURRENT_IDENTITIES))
    val observationPolicy = ObservationPolicy(2, informativeChangedView = true, strictlyAfterDelivery = true)
    val recovery = java.util.Collections.unmodifiableMap(TaskFailure.entries.associateWith(::recoveryFor))
}

class TaskPlan internal constructor(val family: GoalFamily, val goal: RevisionRef, steps: Collection<TaskStep>) {
    val steps = immutable(steps)
}

internal object TaskCompiler {
    fun compile(spec: GoalSpec, policies: TaskPolicyRefs): TaskPlan? {
        val canonical = GoalCompiler.compile(when (spec.requirements.family) {
            GoalFamily.PACK_A -> "PACK-A"
            GoalFamily.SORT_B -> "SORT-B"
        }).requirements ?: return null
        val requirements = spec.requirements
        if (canonical.placements != requirements.placements || canonical.completion != requirements.completion ||
            spec.bindings.map { it.role }.toSet() != canonical.roles.toSet() ||
            spec.bindings.size != canonical.roles.size ||
            spec.bindings.map { it.objectId }.distinct().size != canonical.roles.size ||
            spec.bindings.any { b -> b.objectId.session != EvidenceSession(spec.token) || b.evidence.isEmpty() ||
                b.evidence.any { it.token != spec.token } || b.problems.any { it != GoalFailure.IDENTITY_UNPROVEN } }) return null
        val binding = spec.bindings.associateBy { it.role }
        return TaskPlan(requirements.family, spec.ref, requirements.placements.mapIndexed { index, placement ->
            val item = binding.getValue(placement.item)
            val destination = binding.getValue(placement.destination)
            TaskStep(StepId(index + 1), if (index == 0) null else StepId(index),
                Containment(BoundEntity(item.role, item.objectId), BoundEntity(destination.role, destination.objectId)),
                policies, requirements.evidence.filter { it.subject in setOf(item.role, destination.role) },
                requirements.completion.filter { it.subject == item.role && it.destination == destination.role },
                (item.evidence + destination.evidence).distinct())
        })
    }
}

class InstructionCandidate internal constructor(val context: TaskContext, val placement: Containment,
    val expiresNs: Long, dependencies: Collection<EvidenceId>, val safetyPolicy: String) {
    val action = Action.PLACE
    val dependencies = immutable(dependencies)
}

/** Development text rendering. Communication adapters must receive an independent authorization. */
fun InstructionCandidate.description(): String =
    "Place ${placement.item.role.label} in ${placement.destination.role.label}."

data class DeliveryIdentity(val context: TaskContext, val authorizationId: Long)
data class CaptureBarrier(val completedNs: Long, val clockDomain: String)
data class DeliveredInstruction(val identity: DeliveryIdentity, val completed: CaptureBarrier)

class TaskAcquisition internal constructor(val context: TaskContext, val sequence: Long,
    requirements: Collection<Requirement>, dependencies: Collection<EvidenceId>,
    val issuedNs: Long, val expiresNs: Long, val policies: TaskPolicyRefs,
    val barrier: CaptureBarrier? = null, val purpose: AcquisitionPurpose = AcquisitionPurpose.PRECONDITIONS) {
    val requirements = immutable(requirements)
    val dependencies = immutable(dependencies)
}

class VerificationRequest internal constructor(val context: TaskContext, val delivery: DeliveredInstruction,
    val step: TaskStep, val worldRevision: Long, dependencies: Collection<EvidenceId>,
    excludedObservations: Collection<String>, val expiresNs: Long) {
    val dependencies = immutable(dependencies)
    val excludedObservations = immutable(excludedObservations)
    val policy = step.policies.verification
}

class PlacementCertificate internal constructor(val request: VerificationRequest,
    observations: Collection<EvidenceCapture>, dependencies: Collection<EvidenceId>,
    sceneDependencies: Collection<EvidenceId>, val expiresNs: Long,
    val verificationSeal: com.beside.core.verification.VerificationSeal? = null) {
    val observations = immutable(observations)
    val dependencies = immutable(dependencies)
    val sceneDependencies = immutable(sceneDependencies)
}

class FinalAuditRequest internal constructor(val context: TaskContext, val after: CaptureBarrier,
    val worldRevision: Long, val expiresNs: Long, val policy: String,
    placements: Collection<PlacementCertificate>, mandatory: Collection<GoalRequirement>) {
    val placements = immutable(placements)
    val mandatory = immutable(mandatory)
    val expected = ExpectedObservation.COHERENT_OVERVIEW
    val observationPolicy = ObservationPolicy(1, informativeChangedView = true, strictlyAfterDelivery = true)
}

class PredicateCoverage internal constructor(val requirement: GoalRequirement, evidence: Collection<EvidenceId>) {
    val evidence = immutable(evidence)
}

sealed interface VerificationResult {
    class Verified internal constructor(val request: VerificationRequest, val policy: String,
        val placement: Containment, coverage: Collection<PredicateCoverage>, val expiresNs: Long,
        val informativeChangedView: Boolean,
        val seal: com.beside.core.verification.VerificationSeal? = null) : VerificationResult {
        val coverage = immutable(coverage)
    }
    data class Unresolved(val request: VerificationRequest, val failure: TaskFailure) : VerificationResult
}

sealed interface FinalAuditResult {
    class Verified internal constructor(val request: FinalAuditRequest, val policy: String,
        coverage: Collection<PredicateCoverage>, val coherentOverview: Boolean,
        val seal: com.beside.core.verification.VerificationSeal? = null) : FinalAuditResult {
        val coverage = immutable(coverage)
    }
    data class Unresolved(val request: FinalAuditRequest, val failure: TaskFailure) : FinalAuditResult
}

internal data class TaskLimits(val physical: Int, val perPlacement: Int, val acquisition: Int,
    val verification: Int, val recovery: Int, val deliveryQuery: Int, val audit: Int,
    val sessionNs: Long, val phaseNs: Long) {
    init {
        require(listOf(physical, perPlacement, acquisition, verification, recovery, deliveryQuery, audit)
            .all { it in 0..10000 } && phaseNs > 0 && sessionNs >= phaseNs)
    }
    fun limit(kind: AttemptKind) = when (kind) {
        AttemptKind.PHYSICAL -> physical
        AttemptKind.ACQUISITION -> acquisition
        AttemptKind.VERIFICATION -> verification
        AttemptKind.RECOVERY -> recovery
        AttemptKind.DELIVERY_QUERY -> deliveryQuery
        AttemptKind.FINAL_AUDIT -> audit
    }
}

/** This increment only installs an authority in JVM fixtures. Calls are pure, bounded metadata checks. */
internal interface SyntheticTaskAuthority {
    val refs: TaskPolicyRefs
    val limits: TaskLimits
    fun preconditionFailure(step: TaskStep, world: WorldSnapshot): TaskFailure?
    fun permitsCommunication(candidate: InstructionCandidate, world: WorldSnapshot): Boolean
    fun permitsRetry(step: TaskStep, world: WorldSnapshot, captures: List<EvidenceCapture>): Boolean
}

internal sealed interface TaskEvent {
    data object InvalidateInstructionForMovement : TaskEvent
    data object Evaluate : TaskEvent
    data object Prepare : TaskEvent
    data class Authorization(val candidate: InstructionCandidate, val granted: Boolean, val id: Long) : TaskEvent
    data class Delivery(val id: DeliveryIdentity, val phase: DeliveryPhase, val atNs: Long) : TaskEvent
    data object QueryDelivery : TaskEvent
    data object RequestObservation : TaskEvent
    data class AcquisitionEnded(val request: TaskAcquisition) : TaskEvent
    data class LaunchVerification(val request: VerificationRequest, val evidence: List<EvidenceId>) : TaskEvent
    data class Verification(val result: VerificationResult) : TaskEvent
    data object Advance : TaskEvent
    data class Audit(val result: FinalAuditResult) : TaskEvent
    data class Recover(val evidence: List<EvidenceId> = emptyList()) : TaskEvent
    data object Tick : TaskEvent
}
