package com.beside.core.scheduler

import com.beside.core.evidence.*
import com.beside.core.goals.*
import com.beside.core.ocr.PixelRegion
import com.beside.core.safety.CaptureToken
import com.beside.core.tasks.AcquisitionPurpose
import com.beside.core.tasks.TaskAcquisition
import com.beside.core.world_model.*

class PerceptionJob internal constructor(val id: Long, val token: CaptureToken,
    val context: RevisionRef, val evidenceContext: EvidenceContext, val operation: Operation,
    val requirement: Requirement, val capture: EvidenceCapture, val roi: PixelRegion?,
    dependencies: Collection<EvidenceId>, val createdNs: Long, val deadlineNs: Long,
    val utility: Double, val consent: ConsentContext, val policyReference: String,
    val budgetReference: String, val taskRequest: TaskAcquisition? = null) {
    val dependencies = immutable(dependencies)
    val coordinateFrame = EvidenceFrame.Image(capture.observationId)
    val taskSource = taskRequest?.context?.let { FutureRequirementSource.TaskStep(it.task, it.step, it.attempt) }
    val verificationSource = taskRequest?.takeIf {
        it.purpose in setOf(AcquisitionPurpose.POST_DELIVERY, AcquisitionPurpose.FINAL_OVERVIEW)
    }?.let { FutureRequirementSource.Verification(it.context.task) }
}
data class JobView(val job: PerceptionJob, val state: JobState, val nativeReading: Boolean)
data class SchedulingDecision(val requirement: Requirement, val deficiency: Deficiency,
    val operation: Operation?, val blocker: Blocker?, val utility: Double?, val jobId: Long?)
class SchedulerDiagnostic internal constructor(val context: RevisionRef?, val policy: String?,
    decisions: Collection<SchedulingDecision>, jobs: Collection<JobView>, val reserved: Int,
    val consumed: Int, val dispatched: Long, val attempts: Long, val completed: Long,
    val cancelled: Long, val expired: Long, val latencyNs: Long, val blocker: Blocker?,
    val resources: SchedulerResources?) {
    val decisions = immutable(decisions)
    val jobs = immutable(jobs)
}

/** All methods run under SessionBoundary or one isolated fixture owner. No native calls under this lock.
 * Cancellation invalidates applicability but never acknowledges reader exit on the adapter's behalf.
 */
class PerceptionScheduler internal constructor(private val session: EvidenceSession,
    private val policy: SchedulerPolicy? = null) {
    private data class Entry(val job: PerceptionJob, var state: JobState = JobState.PENDING,
        var reading: Boolean = false)
    private val entries = linkedMapOf<Long, Entry>()
    private var serial = 0L
    private var context: RevisionRef? = null
    private var scope: AcquisitionScope? = null
    private var spec: GoalSpec? = null
    private var taskWork: TaskAcquisition? = null
    private var token: CaptureToken? = null
    private var consent: ConsentContext? = null
    private var until = 0L
    private var closed = false
    private var lastNow = -1L
    private var consumed = 0
    private var reserved = 0
    private var dispatched = 0L
    private var attempts = 0L
    private var completed = 0L
    private var cancelled = 0L
    private var expired = 0L
    private var latency = 0L
    private var decisions = emptyList<SchedulingDecision>()
    private var blocker: Blocker? = Blocker.POLICY
    private var resources: SchedulerResources? = null

    init { policy?.let { require(it.reference.isNotBlank() && it.freshnessReference != "unresolved" &&
        it.maxPending in 1..128 && it.maxInFlight in 1..16 && it.starvationNs > 0 &&
        it.budget.maxOperations in 1..10000) } }

    internal fun bind(diagnostic: GoalDiagnostic?, active: CaptureToken, currentConsent: ConsentContext?, now: Long): Boolean {
        tick(now)
        val p = policy
        val s = diagnostic?.scope
        val g = diagnostic?.spec?.takeIf { diagnostic.status == GoalStatus.ACTIVATED }
        val ref = s?.goal ?: g?.ref
        val valid = !closed && p != null && EvidenceSession(active) == session && currentConsent != null &&
            ((s != null && diagnostic.status == GoalStatus.AWAITING_CLARIFICATION && s.token == active &&
                s.consent == currentConsent && s.budget == p.budget && now >= s.issuedNs && now < s.expiresNs) ||
                (g != null && g.token == active && g.consent == currentConsent))
        if (!valid) { invalidate(); blocker = if(p == null) Blocker.POLICY else Blocker.CONTEXT; return false }
        if (context != ref || token != active || consent != currentConsent || scope !== s || spec !== g) {
            invalidate(JobState.SUPERSEDED)
            context = ref; token = active; consent = currentConsent; scope = s; spec = g
            until = s?.expiresNs ?: Math.addExact(now,p!!.budget.maxDurationNs)
        }
        blocker = null
        return true
    }

    internal fun bindTask(request: TaskAcquisition?, now: Long): Boolean {
        val goal = spec
        val valid = request != null && goal != null && request.context.token == token &&
            request.context.goal == goal.ref && request.context.consent == consent &&
            request.policies.freshness == policy?.freshnessReference && now in request.issuedNs until request.expiresNs &&
            request.requirements.all { r -> goal.bindings.any { it.role == r.role && it.objectId == r.entity } }
        val next = request.takeIf { valid }
        if (next !== taskWork) {
            entries.values.filter { it.job.taskRequest !== next }.forEach { terminate(it, JobState.SUPERSEDED) }
            taskWork = next
        }
        return valid
    }

    private fun requirements(): List<Requirement> {
        scope?.let { s -> return s.subjects.flatMap { role -> listOf(Requirement(role,Need.CLASS), Requirement(role,Need.TEXT)) } }
        return spec?.let { g -> g.requirements.evidence.map { r -> Requirement(r.subject,when(r.kind) {
            RequirementKind.UNIQUE_IDENTITY -> Need.IDENTITY
            RequirementKind.CURRENT_VISIBILITY -> Need.GEOMETRY
            RequirementKind.CATEGORY_TEXT -> Need.TEXT
            else -> Need.UNSUPPORTED
        },g.bindings.singleOrNull { it.role == r.subject }?.objectId,r.expectedText) } }.orEmpty()
    }

    internal fun evaluate(world: WorldSnapshot, frame: SchedulerFrame?, resources: SchedulerResources,
        now: Long, fixtureRequirements: List<Requirement>? = null): SchedulerDiagnostic {
        val started = System.nanoTime()
        this.resources = resources
        tick(now)
        val p = policy
        val active = token
        if (closed || p == null || active == null || context == null || now >= until) {
            blocker = if(p == null) Blocker.POLICY else Blocker.CONTEXT
            return diagnostic()
        }
        // The override is internal for isolated deterministic fixtures; production supplies only compiled requirements.
        val task = taskWork
        val requirements = (fixtureRequirements ?: task?.requirements ?: requirements()).map { r ->
            if(r.entity != null) r else {
                val matches = world.objects.values.filter { obj -> (obj.classes + obj.text).any {
                    (it.record.evidence.value as? EvidenceValue.Text)?.text == r.role.label } }
                // This association is a candidate only; it cannot satisfy Need.IDENTITY.
                if(matches.size == 1) r.copy(entity = matches.single().id) else r
            }
        }
        require(requirements.size <= 128)
        if (world.evaluatedElapsedNs != now || world.objects.keys.any { it.session != session } ||
            world.assessments.keys.any { EvidenceSession(it.token) != session }) {
            blocker = Blocker.CONTEXT; return diagnostic()
        }
        val result = arrayListOf<SchedulingDecision>()
        val records = world.objects.values.flatMap { obj -> obj.classes + obj.text +
            listOfNotNull(obj.currentGeometry,obj.lastSeenGeometry) }.associate { it.record.evidence.id to it.record }
        if(frame != null) entries.values.filter { it.state == JobState.PENDING &&
            it.job.capture.observationId != frame.capture.observationId }.forEach { terminate(it,JobState.SUPERSEDED) }
        for (r in requirements) {
            val a = RequirementAnalyzer.assess(r,world,active,p)
            val op = a.operation
            val allowed = scope?.let { r.role in it.subjects && when(op) {
                Operation.DETECT -> LocalAcquisitionOperation.DETECT in it.operations
                Operation.OCR_ROI -> LocalAcquisitionOperation.OCR_ROI in it.operations
                Operation.TRACK -> LocalAcquisitionOperation.TRACK in it.operations
                else -> false
            } } ?: (spec != null)
            val deps = frame?.detectorDependencies.orEmpty()
            val problem = when {
                !allowed -> Blocker.CONTEXT
                task != null && (now >= task.expiresNs ||
                    task.dependencies.any { !RequirementAnalyzer.supported(it, world, active, p.freshnessReference) }) -> Blocker.DEPENDENCY
                a.blocker != null -> a.blocker
                world.capacityExhausted || !resources.ledgerAvailable -> Blocker.CAPACITY
                a.deficiency == Deficiency.SUFFICIENT -> Blocker.SUFFICIENT
                op == null -> Blocker.UNSUPPORTED
                frame == null || frame.capture.token != active || frame.capture.receivedElapsedNs > now || now >= frame.expiresNs -> Blocker.FRAME
                !frame.qualityEligible -> Blocker.QUALITY
                !r.diversity.permits(frame.capture) -> Blocker.DIVERSITY
                op == Operation.OCR_ROI && frame.rois[r.role] == null -> Blocker.ROI
                op in setOf(Operation.TRACK,Operation.SPATIAL) &&
                    (deps.count { it.predicate == EvidencePredicate.BBOX } < (if(op==Operation.SPATIAL) 2 else 1) || deps.any {
                    it.token != active || it.observationId != frame.capture.observationId ||
                        records[it]?.evidence?.capture != frame.capture ||
                        !RequirementAnalyzer.supported(it,world,active,p.freshnessReference) }) -> Blocker.DEPENDENCY
                resources.pressure == true || resources.batteryRestricted == true || resources.thermalRestricted == true ||
                    (op == Operation.DETECT && !resources.detectorAvailable) ||
                    (op == Operation.OCR_ROI && !resources.ocrAvailable) -> Blocker.RESOURCE
                consumed + reserved >= p.budget.maxOperations -> Blocker.BUDGET
                entries.values.any { it.job.context == context && it.job.requirement == r && it.job.operation == op &&
                    it.job.capture == frame.capture && it.job.roi == frame.rois[r.role] &&
                    it.job.policyReference == p.reference && it.job.taskRequest === task &&
                    it.job.dependencies == (deps + task?.dependencies.orEmpty()).distinct() } -> Blocker.DUPLICATE
                entries.values.count { it.state == JobState.PENDING } >= p.maxPending -> Blocker.QUEUE
                else -> null
            }
            var score: Double? = null
            var id: Long? = null
            var finalProblem = problem
            if (problem == null) {
                score = p.terms(op!!,r)?.score()
                if (score == null) finalProblem = Blocker.POLICY else {
                    id = Math.addExact(serial,1); serial = id
                    val job = PerceptionJob(id,active,context!!,if(scope != null) EvidenceContext() else EvidenceContext(context,task?.context?.task),
                        op,r,frame!!.capture,frame.rois[r.role],(deps + task?.dependencies.orEmpty()).distinct(),
                        now,minOf(until,frame.expiresNs,task?.expiresNs ?: Long.MAX_VALUE),score,
                        consent!!,p.reference,p.budget.reference,task)
                    entries[id] = Entry(job)
                }
            }
            result.add(SchedulingDecision(r,a.deficiency,op,finalProblem,score,id))
        }
        decisions = immutable(result)
        blocker = null
        latency = System.nanoTime()-started
        return diagnostic()
    }

    internal fun reserve(now: Long, resources: SchedulerResources): PerceptionJob? {
        tick(now)
        val p = policy ?: return null
        if (closed || token == null || resources.pressure == true || !resources.ledgerAvailable ||
            resources.batteryRestricted == true || resources.thermalRestricted == true ||
            entries.values.count { it.reading || it.state in setOf(JobState.RESERVED,JobState.DISPATCHED) } + resources.nativeReservations >= p.maxInFlight ||
            consumed+reserved >= p.budget.maxOperations) return null
        val next = entries.values.filter { it.state == JobState.PENDING && when(it.job.operation) {
            Operation.DETECT -> resources.detectorAvailable
            Operation.OCR_ROI -> resources.ocrAvailable
            else -> true
        } }.sortedWith(compareByDescending<Entry> { now-it.job.createdNs >= p.starvationNs }
            .thenBy { if(now-it.job.createdNs >= p.starvationNs) it.job.createdNs else Long.MAX_VALUE }
            .thenByDescending { it.job.utility }.thenBy { it.job.deadlineNs }.thenBy { it.job.id }).firstOrNull() ?: return null
        next.state = JobState.RESERVED; reserved++
        return next.job
    }

    internal fun dispatch(job: PerceptionJob, world: WorldSnapshot, now: Long): Boolean {
        tick(now)
        val e = entries[job.id] ?: return false
        if(e.job !== job || e.state != JobState.RESERVED || !applicable(job,world,now)) return false
        e.state = JobState.DISPATCHED; reserved--; consumed++; dispatched++
        return true
    }
    internal fun started(job: PerceptionJob, world: WorldSnapshot, now: Long): Boolean {
        tick(now)
        val e = entries[job.id] ?: return false
        if(e.job !== job || e.state != JobState.DISPATCHED || !applicable(job,world,now)) return false
        e.state = JobState.RUNNING; e.reading = true; attempts++
        return true
    }
    internal fun applicable(job: PerceptionJob, world: WorldSnapshot, now: Long): Boolean =
        !closed && token == job.token && context == job.context && consent == job.consent && now >= job.createdNs &&
            job.taskRequest === taskWork &&
            world.evaluatedElapsedNs == now &&
            world.objects.keys.all { it.session == session } &&
            world.assessments.keys.all { EvidenceSession(it.token) == session } &&
            now < job.deadlineNs && now < until && !world.capacityExhausted &&
            entries[job.id]?.let { it.job === job && it.state in setOf(JobState.RESERVED,JobState.DISPATCHED,JobState.RUNNING) } == true &&
            job.dependencies.all { RequirementAnalyzer.supported(it,world,job.token,policy!!.freshnessReference) }

    /** Adapter calls only after actual native read exit; result admission remains an independent owner transaction. */
    internal fun finished(job: PerceptionJob, success: Boolean, world: WorldSnapshot, now: Long): Boolean {
        tick(now)
        val e = entries[job.id] ?: return false
        if(e.job !== job || !e.reading) return false
        val accepted = e.state == JobState.RUNNING && applicable(job,world,now)
        e.reading = false
        if(e.state == JobState.RUNNING) e.state = if(accepted && success) JobState.COMPLETED else JobState.FAILED
        if(accepted && success) completed++
        return accepted && success
    }
    internal fun cancel(job: PerceptionJob) { entries[job.id]?.takeIf { it.job === job }?.let { terminate(it,JobState.CANCELLED) } }
    internal fun invalidate(state: JobState = JobState.CANCELLED) {
        entries.values.forEach { terminate(it,state) }
        context = null; token = null; consent = null; scope = null; spec = null; taskWork = null
    }
    internal fun close() { invalidate(); closed = true }
    private fun terminate(e: Entry, state: JobState) {
        if(e.state !in setOf(JobState.PENDING,JobState.RESERVED,JobState.DISPATCHED,JobState.RUNNING)) return
        if(e.state == JobState.RESERVED) reserved--
        e.state = state
        if(state == JobState.EXPIRED) expired++ else cancelled++
    }
    private fun tick(now: Long) {
        require(now >= 0 && now >= lastNow); lastNow = now
        entries.values.filter { now >= it.job.deadlineNs }.forEach { terminate(it,JobState.EXPIRED) }
        // Keep bounded recent terminal entries for diagnostics and exact-frame replay suppression.
        val limit = (policy?.maxPending ?: 1) + (policy?.budget?.maxOperations ?: 1)
        while(entries.size > limit) {
            val old = entries.values.firstOrNull { !it.reading && it.state !in setOf(JobState.PENDING,JobState.RESERVED,JobState.DISPATCHED) } ?: break
            entries.remove(old.job.id)
        }
    }
    fun diagnostic() = SchedulerDiagnostic(context,policy?.reference,decisions,
        entries.values.map { JobView(it.job,it.state,it.reading) },reserved,consumed,dispatched,attempts,
        completed,cancelled,expired,latency,blocker,resources)
}
