package com.beside.core.tasks

import com.beside.core.evidence.*
import com.beside.core.goals.*
import com.beside.core.scheduler.*
import com.beside.core.safety.CaptureToken
import com.beside.core.safety.GoalSafetyPolicy
import com.beside.core.safety.TaskCategory
import com.beside.core.tracking.TrackLifecycle
import com.beside.core.tracking.TrackUncertainty
import com.beside.core.tracking.TrackVisibility
import com.beside.core.world_model.*

class TaskDiagnostic internal constructor(val state: TaskState, val decision: Decision,
    val goal: RevisionRef?, val task: TaskContext?, val family: GoalFamily?, val totalSteps: Int,
    val step: TaskStep?, val failure: TaskFailure?, val delivery: DeliveryPhase,
    val candidate: InstructionCandidate?, val acquisition: TaskAcquisition?, val verification: VerificationRequest?,
    val audit: FinalAuditRequest?, val verifiedSteps: Int, val synthetic: Boolean,
    requirements: Collection<RequirementAssessment>, budgets: Map<AttemptKind, Int>) {
    val requirements = immutable(requirements)
    val remaining = java.util.Collections.unmodifiableMap(LinkedHashMap(budgets))
}

/** SessionBoundary serializes every call. Holds bounded structured metadata only. */
internal class TaskEngine(private val session: EvidenceSession, private val startedNs: Long,
    private val authority: SyntheticTaskAuthority? = null) {
    private val refs = authority?.refs ?: TaskPolicyRefs("unresolved", "unresolved", "unresolved",
        "unresolved", "unresolved", "unresolved", "unresolved")
    private val limits = authority?.limits
    init {
        require(startedNs >= 0)
        if (authority != null) require(listOf(refs.timeout, refs.retry, refs.recovery, refs.verification,
            refs.safety, refs.freshness, refs.observationClock).all { it.isNotBlank() && it != "unresolved" })
    }
    private val sessionUntil = limits?.let { boundedDeadline(startedNs, it.sessionNs) } ?: startedNs
    private val used = IntArray(AttemptKind.entries.size)
    private val placementAttempts = mutableMapOf<Placement, Int>()
    private var serial = 0L
    private var revision = 0L
    private var attempt = 0L
    private var assessmentNs = startedNs
    private var until = sessionUntil
    private var goal: GoalSpec? = null
    private var plan: TaskPlan? = null
    private var index = 0
    private var state = TaskState.GOAL_VALIDATION
    private var decision = Decision.WAIT
    private var failure: TaskFailure? = null
    private var candidate: InstructionCandidate? = null
    private var ticket: DeliveryIdentity? = null
    private var phase = DeliveryPhase.NONE
    private var deliveryAt = -1L
    private var queried = false
    private var acquisition: TaskAcquisition? = null
    private var verification: VerificationRequest? = null
    private var verificationEvidence = emptyList<EvidenceId>()
    private var audit: FinalAuditRequest? = null
    private var assessments = emptyList<RequirementAssessment>()
    private val certificates = mutableListOf<PlacementCertificate>()
    private var retryAfter: Long? = null
    private var uncertainPlacement: Containment? = null
    private var recoverAfter = startedNs

    private val step get() = plan?.steps?.getOrNull(index)
    fun interventionDeadline() = minOf(until, sessionUntil)
    private fun context(): TaskContext? = goal?.let { g -> step?.let {
        TaskContext(g.token, g.ref, RevisionRef("task-${session.processNamespace}-${session.number}-$serial", revision),
            it.id, attempt, g.consent)
    } }

    fun diagnostic() = TaskDiagnostic(state, decision, goal?.ref, context(), plan?.family, plan?.steps?.size ?: 0,
        step, failure, phase, candidate, acquisition, verification, audit, certificates.size, authority != null,
        assessments, if (limits == null) emptyMap() else AttemptKind.entries.associateWith {
            limits.limit(it) - used[it.ordinal]
        })

    fun bind(active: GoalDiagnostic?, token: CaptureToken, consent: ConsentContext, now: Long): Boolean {
        val spec = active?.spec ?: return false
        if (active.status != GoalStatus.ACTIVATED || active.ref != spec.ref || spec.token != token ||
            EvidenceSession(token) != session || spec.consent != consent || now < assessmentNs ||
            state == TaskState.TERMINATED || goal === spec) return false
        clearWork(now)
        goal = spec
        plan = TaskCompiler.compile(spec, refs)
        index = 0
        certificates.clear()
        ++serial
        newAttempt(now)
        when {
            plan == null || !GoalSafetyPolicy.permits(TaskCategory.BOUNDED_TABLETOP) -> route(TaskFailure.INVALID_GOAL, now)
            authority == null -> route(TaskFailure.POLICY_UNRESOLVED, now)
            now >= sessionUntil -> route(TaskFailure.TIMEOUT, now)
            retryAfter != null -> route(TaskFailure.UNKNOWN_DELIVERY, now)
            else -> move(TaskState.EVIDENCE_ACQUISITION, Decision.ACQUIRE)
        }
        return true
    }

    fun fence(next: TaskState, reason: TaskFailure, now: Long) {
        clearWork(now)
        // Old generation certificates remain historical in the ledger, with no executable transfer.
        certificates.clear()
        ++revision
        if (next == TaskState.TERMINATED) {
            goal = null
            plan = null
            assessments = emptyList()
            uncertainPlacement = null
        }
        failure = reason
        move(next, if (next == TaskState.SUSPENDED) Decision.WAIT else Decision.ABSTAIN)
    }

    /** Accepts only exact current work capabilities, under a live capture and consent fence. */
    fun apply(expected: TaskContext, event: TaskEvent, world: WorldSnapshot, now: Long): Boolean {
        if (authority == null || expected != context() || state in terminal ||
            !current(world, now, expected.token)) return false
        if (event == TaskEvent.Tick) return tick(world, now).also { if (it) assessmentNs = now }
        if (now >= until || now >= sessionUntil) return false
        val accepted = when (event) {
            TaskEvent.InvalidateInstructionForMovement ->
                state in setOf(TaskState.AWAITING_AUTHORIZATION, TaskState.AWAITING_DELIVERY) &&
                    route(TaskFailure.SPATIAL_INVALID, now)
            TaskEvent.Evaluate -> state == TaskState.EVIDENCE_ACQUISITION && evaluate(world, now)
            TaskEvent.Prepare -> state == TaskState.DECISION_READY && prepare(world, now)
            is TaskEvent.Authorization -> authorize(event, world, now)
            is TaskEvent.Delivery -> deliver(event, world, now)
            TaskEvent.QueryDelivery -> query()
            TaskEvent.RequestObservation -> requestObservation(now)
            is TaskEvent.AcquisitionEnded -> {
                if (acquisition !== event.request) false
                else { acquisition = null; true }
            }
            is TaskEvent.LaunchVerification -> launch(event, world, now)
            is TaskEvent.Verification -> verify(event.result, world, now)
            TaskEvent.Advance -> state == TaskState.STEP_COMPLETE && advance(world, now)
            is TaskEvent.Audit -> audit(event.result, world, now)
            is TaskEvent.Recover -> recover(event.evidence, world, now)
            TaskEvent.Tick -> false
        }
        if (accepted) assessmentNs = now
        return accepted
    }

    private fun evaluate(world: WorldSnapshot, now: Long): Boolean {
        val assessment = assess(step!!, world)
        val issue = assessment.failure
        if (issue != null && recoveryFor(issue) == Recovery.REACQUIRE && acquisition != null) return false
        assessments = assessment.requirements
        if (world.capacityExhausted) return route(TaskFailure.RESOURCE_EXHAUSTED, now)
        if (issue == null) {
            acquisition = null
            move(TaskState.DECISION_READY, Decision.PREPARE_INSTRUCTION)
            return true
        }
        if (recoveryFor(issue) != Recovery.REACQUIRE) return route(issue, now)
        failure = issue
        if (acquisition == null) {
            val unresolved = assessments.filter { it.deficiency != Deficiency.SUFFICIENT }.map { it.requirement }
            val requirements = unresolved.ifEmpty {
                val barrier = Diversity(afterElapsedNs = now, captureClockDomain = refs.observationClock)
                assessments.map { it.requirement.copy(diversity = barrier) }
            }
            if (!charge(AttemptKind.ACQUISITION)) return route(TaskFailure.RETRY_EXHAUSTED, now)
            acquisition = TaskAcquisition(context()!!, used[AttemptKind.ACQUISITION.ordinal].toLong(),
                requirements, assessment.dependencies, now, until, refs)
        }
        return true
    }

    private fun prepare(world: WorldSnapshot, now: Long): Boolean {
        val assessment = assess(step!!, world)
        assessment.failure?.let { return route(it, now) }
        if (retryAfter != null) return route(TaskFailure.UNKNOWN_DELIVERY, now)
        val placement = step!!.postcondition
        val key = Placement(placement.item.role, placement.destination.role)
        if ((placementAttempts[key] ?: 0) >= limits!!.perPlacement ||
            used[AttemptKind.PHYSICAL.ordinal] >= limits.physical) return route(TaskFailure.RETRY_EXHAUSTED, now)
        candidate = InstructionCandidate(context()!!, step!!.postcondition, until, assessment.dependencies, refs.safety)
        move(TaskState.AWAITING_AUTHORIZATION, Decision.REQUEST_AUTHORIZATION)
        return true
    }

    private fun authorize(event: TaskEvent.Authorization, world: WorldSnapshot, now: Long): Boolean {
        if (state != TaskState.AWAITING_AUTHORIZATION || candidate !== event.candidate || event.id <= 0) return false
        if (!event.granted || !authority!!.permitsCommunication(event.candidate, world))
            return route(TaskFailure.AUTHORIZATION_DENIED, now)
        actionFailure(world)?.let { return route(it, now) }
        ticket = DeliveryIdentity(event.candidate.context, event.id)
        phase = DeliveryPhase.AUTHORIZED
        deliveryAt = now
        move(TaskState.AWAITING_DELIVERY, Decision.AWAIT_DELIVERY)
        return true
    }

    private fun deliver(event: TaskEvent.Delivery, world: WorldSnapshot, now: Long): Boolean {
        if (state != TaskState.AWAITING_DELIVERY || event.id != ticket || event.atNs !in deliveryAt..now ||
            event.atNs >= until) return false
        if (event.phase in setOf(DeliveryPhase.UNKNOWN, DeliveryPhase.FAILED, DeliveryPhase.INTERRUPTED,
                DeliveryPhase.CANCELLED_BEFORE_START)) {
            val committed = phase in setOf(DeliveryPhase.START_COMMITTED, DeliveryPhase.STARTED)
            if (event.phase == DeliveryPhase.CANCELLED_BEFORE_START && committed ||
                event.phase == DeliveryPhase.INTERRUPTED && !committed) return false
            route(if (event.phase == DeliveryPhase.CANCELLED_BEFORE_START) TaskFailure.CANCELLED
                else TaskFailure.UNKNOWN_DELIVERY, now)
            phase = event.phase
            return true
        }
        val expected = when (phase) {
            DeliveryPhase.AUTHORIZED -> DeliveryPhase.ACCEPTED
            DeliveryPhase.ACCEPTED -> DeliveryPhase.START_COMMITTED
            DeliveryPhase.START_COMMITTED -> DeliveryPhase.STARTED
            DeliveryPhase.STARTED -> DeliveryPhase.COMPLETED
            else -> return false
        }
        if (event.phase != expected) return false
        actionFailure(world)?.let { return route(it, now) }
        if (expected == DeliveryPhase.START_COMMITTED) {
            if (event.atNs != now) return false
            val p = step!!.postcondition.let { Placement(it.item.role, it.destination.role) }
            val count = placementAttempts[p] ?: 0
            if (count >= limits!!.perPlacement || !charge(AttemptKind.PHYSICAL))
                return route(TaskFailure.RETRY_EXHAUSTED, now)
            placementAttempts[p] = count + 1
        }
        phase = expected
        deliveryAt = event.atNs
        if (phase == DeliveryPhase.COMPLETED) {
            val issued = candidate!!
            val barrier = CaptureBarrier(event.atNs, refs.observationClock)
            val exclusions = records(world).values.filter { it.evidence.capture.captureNs <= event.atNs }
                .map { it.evidence.capture.observationId }.distinct()
            until = phaseDeadline(now)
            verification = VerificationRequest(event.id.context, DeliveredInstruction(event.id, barrier),
                step!!, world.revision, issued.dependencies, exclusions, until)
            move(TaskState.RE_OBSERVATION, Decision.REOBSERVE)
        }
        return true
    }

    private fun query(): Boolean {
        if (state != TaskState.AWAITING_DELIVERY || queried || !charge(AttemptKind.DELIVERY_QUERY)) return false
        queried = true
        return true
    }

    private fun requestObservation(now: Long): Boolean {
        if (acquisition != null || state !in setOf(TaskState.RE_OBSERVATION, TaskState.FINAL_AUDIT,
                TaskState.RECOVERY, TaskState.CLARIFICATION, TaskState.UNKNOWN)) return false
        val barrier = when (state) {
            TaskState.RE_OBSERVATION -> verification!!.delivery.completed
            TaskState.FINAL_AUDIT -> audit!!.after
            else -> CaptureBarrier(retryAfter ?: recoverAfter, refs.observationClock)
        }
        val purpose = when (state) {
            TaskState.RE_OBSERVATION -> AcquisitionPurpose.POST_DELIVERY
            TaskState.FINAL_AUDIT -> AcquisitionPurpose.FINAL_OVERVIEW
            else -> AcquisitionPurpose.RECOVERY
        }
        val excluded = verification?.excludedObservations.orEmpty() +
            audit?.placements.orEmpty().flatMap { it.observations.map(EvidenceCapture::observationId) }
        val selected = if (state == TaskState.FINAL_AUDIT) plan!!.steps else listOf(step!!)
        val diversity = Diversity(afterElapsedNs = barrier.completedNs, captureClockDomain = barrier.clockDomain,
            excludedObservations = immutable(excluded.distinct()))
        val requirements = selected.flatMap { s ->
            listOf(s.postcondition.item, s.postcondition.destination).flatMap { b ->
                listOf(Requirement(b.role, Need.GEOMETRY, b.id, diversity = diversity),
                    Requirement(b.role, Need.TEXT, b.id, b.role.label, diversity)) +
                    listOf(Need.IDENTITY, Need.PHYSICAL_CONTAINMENT, Need.INFORMATIVE_VIEW,
                        Need.PHYSICAL_CONTINUITY, Need.CAPTURE_QUALITY).map {
                        Requirement(b.role, it, b.id, diversity = diversity)
                    } + if (purpose == AcquisitionPurpose.FINAL_OVERVIEW)
                        listOf(Requirement(b.role, Need.FINAL_OVERVIEW, b.id, diversity = diversity)) else emptyList()
            }
        }.distinct()
        if (!charge(AttemptKind.ACQUISITION)) return route(TaskFailure.RETRY_EXHAUSTED, now)
        acquisition = TaskAcquisition(context()!!, used[AttemptKind.ACQUISITION.ordinal].toLong(), requirements,
            emptyList(), now, until, refs, barrier, purpose)
        return true
    }

    private fun launch(event: TaskEvent.LaunchVerification, world: WorldSnapshot, now: Long): Boolean {
        val request = verification ?: return false
        if (state != TaskState.RE_OBSERVATION || event.request !== request || world.capacityExhausted ||
            event.evidence.size !in 1..128 || !historicalApplicable(request.dependencies, world)) return false
        val observations = observations(event.evidence, request.delivery.completed, request.excludedObservations, world)
            ?: return false
        if (!covers(request.step, event.evidence, world) ||
            observations.map { it.captureNs }.distinct().size < request.step.observationPolicy.distinctViews) return false
        if (!charge(AttemptKind.VERIFICATION)) return route(TaskFailure.RETRY_EXHAUSTED, now)
        verificationEvidence = immutable(event.evidence.distinct())
        acquisition = null
        move(TaskState.VERIFICATION, Decision.VERIFY)
        return true
    }

    private fun verify(result: VerificationResult, world: WorldSnapshot, now: Long): Boolean {
        val request = verification ?: return false
        if (state != TaskState.VERIFICATION) return false
        if (result is VerificationResult.Unresolved) {
            if (result.request !== request || result.failure !in verificationFailures) return false
            return route(result.failure, now)
        }
        result as VerificationResult.Verified
        val seal = result.seal ?: return false
        if (seal.request !== request || !seal.applicable(world, now) || result.expiresNs != seal.expiresNs) return false
        if (result.request !== request || world.capacityExhausted || certificates.size != index ||
            result.policy != refs.verification || result.placement != step!!.postcondition ||
            result.expiresNs <= now || result.expiresNs > sessionUntil || !result.informativeChangedView) return false
        val required = step!!.completion.filter { it.kind != RequirementKind.FINAL_COHERENT_COVERAGE }
        val ids = coverage(result.coverage, required, world) ?: return false
        if (ids.toSet() != seal.dependencies.filter { it.role == com.beside.core.verification.DependencyRole.CURRENT }
                .map { it.evidence }.toSet()) return false
        if (!verificationEvidence.containsAll(ids) || !historicalApplicable(request.dependencies, world)) return false
        val captures = observations(ids, request.delivery.completed, request.excludedObservations, world) ?: return false
        if (captures.map { it.captureNs }.distinct().size < step!!.observationPolicy.distinctViews ||
            !currentEntities(step!!, world)) return false
        val scene = sceneDependencies(request.step, world) ?: return false
        certificates.add(PlacementCertificate(request, captures, ids, scene, result.expiresNs, seal))
        candidate = null
        verification = null
        verificationEvidence = emptyList()
        until = phaseDeadline(now)
        move(TaskState.STEP_COMPLETE, Decision.ADVANCE)
        return true
    }

    private fun advance(world: WorldSnapshot, now: Long): Boolean {
        val invalid = certificates.indexOfFirst { !applicable(it, world, now) }
        if (invalid >= 0) return rewind(invalid, now)
        if (index + 1 < plan!!.steps.size) {
            ++index
            newAttempt(now)
            move(TaskState.EVIDENCE_ACQUISITION, Decision.ACQUIRE)
            return true
        }
        if (!charge(AttemptKind.FINAL_AUDIT)) return route(TaskFailure.RETRY_EXHAUSTED, now)
        until = phaseDeadline(now)
        audit = FinalAuditRequest(context()!!, certificates.last().request.delivery.completed, world.revision,
            until, refs.verification, certificates, plan!!.steps.flatMap { it.completion })
        move(TaskState.FINAL_AUDIT, Decision.AUDIT)
        return true
    }

    private fun audit(result: FinalAuditResult, world: WorldSnapshot, now: Long): Boolean {
        val request = audit ?: return false
        if (state != TaskState.FINAL_AUDIT) return false
        if (result is FinalAuditResult.Unresolved) {
            if (result.request !== request || result.failure !in verificationFailures) return false
            return route(result.failure, now)
        }
        result as FinalAuditResult.Verified
        if (result.request !== request || world.capacityExhausted || certificates.size != plan!!.steps.size ||
            result.policy != refs.verification || !result.coherentOverview) return false
        val invalid = certificates.indexOfFirst { !applicable(it,world,now) }
        if (invalid >= 0) return rewind(invalid, now)
        val seal = result.seal ?: return false
        if (seal.audit !== request || !seal.applicable(world, now)) return false
        val ids = coverage(result.coverage, request.mandatory, world) ?: return false
        if (ids.toSet() != seal.dependencies.filter { it.role == com.beside.core.verification.DependencyRole.CURRENT }
                .map { it.evidence }.toSet()) return false
        val excluded = certificates.flatMap { c -> c.observations.map { it.observationId } +
            c.request.excludedObservations }.distinct()
        val captures = observations(ids, request.after, excluded, world) ?: return false
        // A single shared overview requires explicit item coverage in that same observation.
        if (captures.size != 1) return false
        audit = null
        acquisition = null
        move(TaskState.COMPLETED, Decision.COMPLETE)
        return true
    }

    private fun recoveryNeedsNewScene() = retryAfter != null || recoveryFor(failure!!) == Recovery.REOBSERVE_OUTCOME

    private fun recover(evidence: List<EvidenceId>, world: WorldSnapshot, now: Long): Boolean {
        if (state !in setOf(TaskState.RECOVERY, TaskState.CLARIFICATION, TaskState.UNKNOWN)) return false
        if (world.capacityExhausted) return route(TaskFailure.RESOURCE_EXHAUSTED, now)
        if (recoveryNeedsNewScene()) {
            // A replacement goal cannot silently clear a potentially delivered action for other entities.
            if (uncertainPlacement != null && uncertainPlacement != step?.postcondition) return false
            val barrier = CaptureBarrier(retryAfter ?: recoverAfter, refs.observationClock)
            if (evidence.size !in 1..128 || !covers(step!!, evidence, world)) return false
            val captures = observations(evidence, barrier, emptyList(), world) ?: return false
            if (!authority!!.permitsRetry(step!!, world, captures)) return false
        } else if (assess(step!!, world).failure != null) return false
        if (!charge(AttemptKind.RECOVERY)) return route(TaskFailure.RETRY_EXHAUSTED, now)
        retryAfter = null
        uncertainPlacement = null
        newAttempt(now)
        val invalid = certificates.indexOfFirst { !applicable(it, world, now) }
        if (invalid >= 0) return rewind(invalid, now)
        // Audit or inter-step timeout recovery can reconsider the committed step without another instruction.
        if (certificates.size == index + 1) {
            move(TaskState.STEP_COMPLETE, Decision.ADVANCE)
            return true
        }
        move(TaskState.EVIDENCE_ACQUISITION, Decision.ACQUIRE)
        return true
    }

    private fun tick(world: WorldSnapshot, now: Long): Boolean {
        if (now >= sessionUntil) {
            clearWork(now)
            failure = TaskFailure.TIMEOUT
            move(TaskState.ABSTAIN, Decision.ABSTAIN)
            return true
        }
        if (now >= until && state in setOf(TaskState.UNKNOWN, TaskState.RECOVERY, TaskState.CLARIFICATION))
            return route(TaskFailure.RETRY_EXHAUSTED, now)
        if (now >= until) return route(TaskFailure.TIMEOUT, now)
        if (state in setOf(TaskState.AWAITING_AUTHORIZATION, TaskState.AWAITING_DELIVERY))
            actionFailure(world)?.let { return route(it, now) }
        val invalid = certificates.indexOfFirst { !applicable(it,world,now) }
        if (invalid >= 0) return rewind(invalid, now)
        return false
    }

    private fun rewind(first: Int, now: Long): Boolean {
        clearWork(now)
        while (certificates.size > first) certificates.removeLast()
        index = first
        ++revision
        retryAfter = maxOf(retryAfter ?: now, now)
        return route(TaskFailure.VERIFICATION_FAILED, now)
    }

    private fun route(reason: TaskFailure, now: Long): Boolean {
        val possibleAction = phase in setOf(DeliveryPhase.START_COMMITTED, DeliveryPhase.STARTED, DeliveryPhase.COMPLETED)
        clearWork(now)
        until = phaseDeadline(now)
        recoverAfter = now
        failure = reason
        when {
            recoveryFor(reason) == Recovery.ABSTAIN -> move(TaskState.ABSTAIN, Decision.ABSTAIN)
            reason == TaskFailure.UNKNOWN_DELIVERY || possibleAction -> move(TaskState.UNKNOWN, Decision.UNKNOWN)
            recoveryFor(reason) == Recovery.REACQUIRE -> move(TaskState.RECOVERY, Decision.RECOVER)
            recoveryFor(reason) == Recovery.CLARIFY -> move(TaskState.CLARIFICATION, Decision.CLARIFY)
            recoveryFor(reason) == Recovery.REOBSERVE_OUTCOME -> move(TaskState.UNKNOWN, Decision.UNKNOWN)
            recoveryFor(reason) == Recovery.SUSPEND -> move(TaskState.SUSPENDED, Decision.WAIT)
            else -> move(TaskState.ABSTAIN, Decision.ABSTAIN)
        }
        return true
    }

    private fun clearWork(now: Long) {
        if (phase in setOf(DeliveryPhase.START_COMMITTED, DeliveryPhase.STARTED, DeliveryPhase.COMPLETED) &&
            state !in setOf(TaskState.STEP_COMPLETE, TaskState.FINAL_AUDIT, TaskState.COMPLETED)) {
            retryAfter = maxOf(retryAfter ?: now, now)
            uncertainPlacement = candidate?.placement ?: step?.postcondition
            phase = DeliveryPhase.UNKNOWN
        } else phase = DeliveryPhase.NONE
        ticket = null
        candidate = null
        acquisition = null
        verification = null
        verificationEvidence = emptyList()
        audit = null
        queried = false
    }

    private fun newAttempt(now: Long) {
        clearWork(now)
        ++attempt
        ++revision
        failure = null
        assessments = emptyList()
        until = phaseDeadline(now)
    }

    private fun move(next: TaskState, nextDecision: Decision) {
        state = next
        decision = nextDecision
    }

    private fun phaseDeadline(now: Long) = minOf(sessionUntil, boundedDeadline(now, limits?.phaseNs ?: 0))
    private fun charge(kind: AttemptKind): Boolean {
        if (used[kind.ordinal] >= limits!!.limit(kind)) return false
        used[kind.ordinal]++
        return true
    }

    private fun current(world: WorldSnapshot, now: Long, token: CaptureToken) =
        now >= assessmentNs && world.evaluatedElapsedNs == now &&
            world.objects.keys.all { it.session == session } &&
            world.assessments.keys.all { EvidenceSession(it.token) == session } && EvidenceSession(token) == session

    private fun supported(id: EvidenceId, world: WorldSnapshot) =
        RequirementAnalyzer.supported(id, world, goal!!.token, refs.freshness)

    private fun historicalApplicable(ids: List<EvidenceId>, world: WorldSnapshot): Boolean {
        fun valid(id: EvidenceId, path: Set<EvidenceId>): Boolean {
            val a = world.assessments[id] ?: return false
            return id !in path && id.token == goal!!.token && a.evidenceId == id &&
                a.contradictions.isEmpty() && a.policy == refs.freshness &&
                a.applicability in setOf(Applicability.CURRENT, Applicability.STALE) &&
                a.supports.all { valid(it, path + id) }
        }
        return ids.all { valid(it, emptySet()) }
    }

    private fun actionFailure(world: WorldSnapshot): TaskFailure? {
        val c = candidate ?: return TaskFailure.SPATIAL_INVALID
        if (world.capacityExhausted) return TaskFailure.RESOURCE_EXHAUSTED
        val reasons = c.dependencies.flatMap { world.assessments[it]?.reasons.orEmpty() }
        if (InvalidationReason.CAMERA_MOVED in reasons) return TaskFailure.CAMERA_MOVED
        assess(step!!, world).failure?.let { return it }
        if (!c.dependencies.all { supported(it, world) }) return TaskFailure.SPATIAL_INVALID
        if (!authority!!.permitsCommunication(c, world)) return TaskFailure.AUTHORIZATION_DENIED
        return null
    }

    private fun records(world: WorldSnapshot) = world.objects.values.flatMap { obj -> obj.classes + obj.text +
        listOfNotNull(obj.currentGeometry, obj.lastSeenGeometry) }.associate { it.record.evidence.id to it.record }

    private fun observations(ids: List<EvidenceId>, barrier: CaptureBarrier, excluded: List<String>, world: WorldSnapshot): List<EvidenceCapture>? {
        val records = records(world)
        val captures = ids.map { id ->
            if (!supported(id, world)) return null
            val c = records[id]?.evidence?.capture ?: return null
            if (c.token != goal!!.token || c.observationId in excluded || c.captureClockDomain != barrier.clockDomain ||
                c.captureNs <= barrier.completedNs || c.captureNs > c.receivedElapsedNs ||
                c.receivedElapsedNs > world.evaluatedElapsedNs) return null
            c
        }.distinct()
        if (captures.isEmpty() || captures.groupBy { it.observationId }.any { it.value.size != 1 }) return null
        return captures
    }

    private fun coverage(coverage: List<PredicateCoverage>, required: List<GoalRequirement>, world: WorldSnapshot): List<EvidenceId>? {
        if (coverage.size != required.size || coverage.map { it.requirement }.toSet() != required.toSet()) return null
        for (c in coverage) {
            val target = plan!!.steps.single { it.postcondition.item.role == c.requirement.subject }
            if (c.evidence.size !in 1..128 || !covers(target, c.evidence, world) ||
                c.evidence.any { !supported(it, world) }) return null
        }
        return coverage.flatMap { it.evidence }.distinct()
    }

    private fun covers(step: TaskStep, ids: List<EvidenceId>, world: WorldSnapshot) =
        listOf(step.postcondition.item, step.postcondition.destination).all { binding ->
            world.objects[binding.id]?.let { obj -> ids.any { id ->
                id in obj.evidence && world.objects.values.none { it.id != obj.id && id in it.evidence }
            } } == true
        }

    private fun currentEntities(step: TaskStep, world: WorldSnapshot) = assess(step, world).failure == null
    private fun sceneDependencies(step: TaskStep, world: WorldSnapshot): List<EvidenceId>? =
        listOf(step.postcondition.item, step.postcondition.destination).map { binding ->
            world.objects[binding.id]?.currentGeometry?.record?.evidence?.id ?: return null
        }

    private fun applicable(c: PlacementCertificate, world: WorldSnapshot, now: Long) =
        !world.capacityExhausted && now < c.expiresNs && c.request.context.token == goal!!.token &&
            c.verificationSeal?.applicable(world, now) == true &&
            c.request.context.goal == goal!!.ref && c.dependencies.all { supported(it, world) } &&
            c.sceneDependencies == sceneDependencies(c.request.step, world) &&
            c.sceneDependencies.all { supported(it, world) } &&
            currentEntities(c.request.step, world)

    private data class Assessment(val requirements: List<RequirementAssessment>, val dependencies: List<EvidenceId>,
        val failure: TaskFailure?)

    private fun assess(step: TaskStep, world: WorldSnapshot): Assessment {
        val assessed = mutableListOf<RequirementAssessment>()
        var issue: TaskFailure? = null
        fun mark(f: TaskFailure) {
            if (issue == null || recoveryFor(f) != Recovery.REACQUIRE) issue = f
        }
        for (b in listOf(step.postcondition.item, step.postcondition.destination)) {
            val obj = world.objects[b.id]
            val texts = listOf(b.role.label) + step.hardEvidence.filter {
                it.subject == b.role && it.kind == RequirementKind.CATEGORY_TEXT
            }.mapNotNull { it.expectedText }
            for (text in texts) {
                val candidates = obj?.text.orEmpty().filter {
                    (it.record.evidence.value as? EvidenceValue.Text)?.text == text
                }.map { it.record.evidence.id }
                val duplicate = text == b.role.label && world.objects.values.any { other ->
                    other.id != b.id && other.text.any { (it.record.evidence.value as? EvidenceValue.Text)?.text == text &&
                        supported(it.record.evidence.id, world) }
                }
                val valid = candidates.filter { supported(it, world) }
                val r = Requirement(b.role, Need.TEXT, b.id, text)
                val status = when {
                    duplicate -> Deficiency.AMBIGUOUS_IDENTITY
                    candidates.any { world.assessments[it]?.applicability == Applicability.CONTRADICTED } -> Deficiency.CONTRADICTED
                    valid.isNotEmpty() -> Deficiency.SUFFICIENT
                    candidates.any { world.assessments[it]?.applicability in setOf(Applicability.STALE, Applicability.EXPIRED) } -> Deficiency.EXPIRED
                    else -> Deficiency.MISSING
                }
                when (status) {
                    Deficiency.AMBIGUOUS_IDENTITY -> mark(TaskFailure.AMBIGUOUS_IDENTITY)
                    Deficiency.CONTRADICTED -> mark(TaskFailure.CONTRADICTION)
                    Deficiency.EXPIRED -> mark(TaskFailure.EXPIRED_EVIDENCE)
                    Deficiency.MISSING -> mark(TaskFailure.MISSING_EVIDENCE)
                    else -> Unit
                }
                assessed += RequirementAssessment(r, status, immutable(valid), Operation.OCR_ROI)
            }
            val geometry = obj?.currentGeometry?.record?.evidence?.id?.takeIf { supported(it, world) }
            val visible = obj?.visibility == TrackVisibility.VISIBLE && geometry != null
            if (!visible) mark(when (obj?.lifecycle) {
                TrackLifecycle.LOST, TrackLifecycle.EXPIRED -> TaskFailure.TRACK_LOST
                else -> if (obj?.visibility == TrackVisibility.NOT_VISIBLE) TaskFailure.OCCLUDED else TaskFailure.SPATIAL_INVALID
            })
            assessed += RequirementAssessment(Requirement(b.role, Need.GEOMETRY, b.id),
                if (visible) Deficiency.SUFFICIENT else Deficiency.MISSING, immutable(listOfNotNull(geometry)), Operation.DETECT)
            if (obj?.identity == IdentityStatus.AMBIGUOUS ||
                obj?.uncertainty.orEmpty().any { it != TrackUncertainty.IDENTITY_UNVERIFIED }) mark(TaskFailure.AMBIGUOUS_IDENTITY)
            if (obj?.evidence.orEmpty().any { world.assessments[it]?.let { a ->
                    a.applicability == Applicability.CONTRADICTED || a.contradictions.isNotEmpty()
                } == true }) mark(TaskFailure.CONTRADICTION)
        }
        val baseDependencies = assessed.flatMap { it.dependencies }.distinct()
        if (issue == null) authority?.preconditionFailure(step, world)?.let(::mark)
        return Assessment(immutable(assessed), baseDependencies, issue)
    }

    private companion object {
        val terminal = setOf(TaskState.ABSTAIN, TaskState.COMPLETED, TaskState.SUSPENDED, TaskState.CANCELLED, TaskState.TERMINATED)
        val verificationFailures = setOf(TaskFailure.WRONG_ITEM, TaskFailure.WRONG_DESTINATION, TaskFailure.UNOBSERVABLE,
            TaskFailure.CONTRADICTION, TaskFailure.VERIFICATION_FAILED, TaskFailure.OCCLUDED, TaskFailure.CAMERA_MOVED)
        fun boundedDeadline(now: Long, duration: Long) = if (now > Long.MAX_VALUE - duration) Long.MAX_VALUE else now + duration
    }
}
