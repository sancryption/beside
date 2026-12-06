package com.beside.core.safety

import com.beside.core.evidence.AdmissionResult
import com.beside.core.evidence.EvidenceLedger
import com.beside.core.evidence.EvidenceRecord
import com.beside.core.evidence.EvidenceRejection
import com.beside.core.evidence.EvidenceSession
import com.beside.core.evidence.LedgerDiagnostics
import com.beside.core.evidence.NormalizedEvidence
import java.util.UUID
import com.beside.core.world_model.*
import com.beside.core.goals.*
import com.beside.core.evidence.RevisionRef
import com.beside.core.scheduler.*
import com.beside.core.tasks.*
import com.beside.core.verification.*

/** Implementation-local capture lifecycle, separate from deterministic task progression. */
enum class CaptureState { INACTIVE, READY, CAPTURING, PAUSED, FAULT }
enum class TaskCategory {
    BOUNDED_TABLETOP, NAVIGATION, ROAD_CROSSING, COLLISION_CLEARANCE, EMERGENCY,
    MEDICATION, HAZARDOUS_EQUIPMENT, PAYMENT, HOUSEHOLD_EXECUTION, UNKNOWN,
}
enum class TaskRejection { PROHIBITED, IMPLEMENTATION_UNAVAILABLE }
object GoalSafetyPolicy {
    fun permits(category: TaskCategory) = category == TaskCategory.BOUNDED_TABLETOP
}
enum class ControlMessage {
    READY, SESSION_READY, CAMERA_STARTING, CAMERA_ACTIVE, PAUSED, ENDED, PERMISSION_REQUIRED,
    CAMERA_UNAVAILABLE, CLEANUP_FAILED, CAPTURE_EXPIRED,
}
data class CaptureToken(val processNamespace: String, val session: Long, val generation: Long)
data class CaptureSnapshot(
    val state: CaptureState = CaptureState.INACTIVE,
    val token: CaptureToken? = null,
    val message: ControlMessage = ControlMessage.READY,
    val cameraConfirmed: Boolean = false,
)

/** Explicit experimental limits, not calibrated task/scheduler policy. No persistence. */
data class DevelopmentCapturePolicy(
    val maxCaptureNs: Long = 600_000_000_000L,
    val maxFrameLeaseNs: Long = 100_000_000L,
) {
    init {
        require(maxCaptureNs in 1..600_000_000_000L)
        require(maxFrameLeaseNs in 1..100_000_000L)
    }
}

internal data class SyntheticSessionPolicies(val goal: SyntheticGoalAuthorization, val task: SyntheticTaskAuthority,
    val freshness: FreshnessPolicy, val scheduler: SchedulerPolicy? = null,
    val verificationPolicy: ExperimentalVerificationPolicy? = null, val cueSource: SyntheticCueSource? = null)

/** Serialized control fence shared by capture admission and all UI state feedback. */
class SessionBoundary internal constructor(
    private val nowNs: () -> Long,
    private val policy: DevelopmentCapturePolicy,
    private val namespace: String,
    private val synthetic: SyntheticSessionPolicies?,
) {
    constructor(nowNs: () -> Long, policy: DevelopmentCapturePolicy = DevelopmentCapturePolicy(),
        namespace: String = UUID.randomUUID().toString()) : this(nowNs, policy, namespace, null)

    private var counter = 0L
    private var generation = 0L
    private var permission = false
    private var consent = false
    private var foreground = false
    private var deadline = 0L
    private var current = CaptureSnapshot()
    private var evidence: EvidenceLedger? = null
    private var world: SessionWorldModel? = null
    private var goals: GoalManager? = null
    private var scheduler: PerceptionScheduler? = null
    private var task: TaskEngine? = null
    private var verifier = PhysicalVerifier()
    private var verificationDiagnostic: VerificationDiagnostic? = null

    @Synchronized fun snapshot(): CaptureSnapshot = current

    @Synchronized fun start(): CaptureSnapshot {
        if (current.state != CaptureState.INACTIVE) return current
        counter = Math.addExact(counter, 1)
        generation = Math.addExact(generation, 1)
        consent = false
        current = CaptureSnapshot(CaptureState.READY, token(), ControlMessage.SESSION_READY)
        evidence = EvidenceLedger(EvidenceSession(token()))
        world = SessionWorldModel(EvidenceSession(token()), synthetic?.freshness ?: UnresolvedFreshness)
        goals = GoalManager(token(), synthetic?.goal)
        scheduler = PerceptionScheduler(EvidenceSession(token()), synthetic?.scheduler)
        task = TaskEngine(EvidenceSession(token()), nowNs(), synthetic?.task)
        verifier = PhysicalVerifier(synthetic?.verificationPolicy, synthetic?.cueSource)
        verificationDiagnostic = null
        return current
    }

    @Synchronized fun permissions(granted: Boolean): CaptureSnapshot {
        permission = granted
        if (!granted && current.state == CaptureState.CAPTURING) pause(ControlMessage.PERMISSION_REQUIRED)
        if (!granted && current.state == CaptureState.READY) current = current.copy(message = ControlMessage.PERMISSION_REQUIRED)
        return current
    }

    @Synchronized fun foreground(value: Boolean): CaptureSnapshot {
        foreground = value
        if (!value) pause()
        return current
    }

    @Synchronized fun enableCamera(explicitConsent: Boolean): CaptureSnapshot {
        if (current.state != CaptureState.READY || !foreground) return current
        consent = explicitConsent
        if (!permission || !consent) {
            current = current.copy(message = ControlMessage.PERMISSION_REQUIRED)
            return current
        }
        deadline = Math.addExact(nowNs(), policy.maxCaptureNs)
        current = current.copy(state = CaptureState.CAPTURING, message = ControlMessage.CAMERA_STARTING)
        return current
    }

    @Synchronized fun admits(token: CaptureToken): Boolean {
        if (current.state == CaptureState.CAPTURING && nowNs() >= deadline) pause(ControlMessage.CAPTURE_EXPIRED)
        return current.token == token && current.state == CaptureState.CAPTURING &&
            permission && consent && foreground
    }

    @Synchronized fun frameArrived(token: CaptureToken): Boolean {
        if (!admits(token)) return false
        current = current.copy(cameraConfirmed = true, message = ControlMessage.CAMERA_ACTIVE)
        return true
    }

    /** Commit and stop/revocation share the control lock. The scoped check also fences individual jobs. */
    @Synchronized fun admitEvidence(token: CaptureToken, normalized: NormalizedEvidence,
        scopedPermission: () -> Boolean): AdmissionResult {
        val ledger = evidence ?: return AdmissionResult(rejection = EvidenceRejection.DELETED)
        if (EvidenceSession(token) != EvidenceSession(current.token ?: return AdmissionResult(
                rejection = EvidenceRejection.DELETED))) return AdmissionResult(rejection = EvidenceRejection.FOREIGN_SESSION)
        fun authorized() = admits(token) && scopedPermission()
        return when (normalized) {
            is NormalizedEvidence.Batch -> {
                if (normalized.capture.token != token) return AdmissionResult(rejection = EvidenceRejection.INVALID_CONTEXT)
                ledger.admit(token, normalized.records, nowNs, ::authorized).also {
                    if (it.rejection == null) world?.refresh(ledger, nowNs(), current.token)?.let(::revalidate)
                }
            }
            is NormalizedEvidence.Rejected -> {
                val reason = if (authorized()) normalized.reason else EvidenceRejection.CANCELLED
                ledger.recordRejection(reason)
                AdmissionResult(rejection = reason)
            }
        }
    }

    @Synchronized fun worldSnapshot(): WorldSnapshot? {
        val ledger = evidence ?: return null
        current.token?.let { admits(it) }
        return world?.refresh(ledger, nowNs(), current.token)?.also(::revalidate)
    }

    @Synchronized fun invalidateWorldGeometry(reason: InvalidationReason, tableOnly: Boolean = false) {
        world?.invalidateGeometry(reason, tableOnly)
        worldSnapshot()
    }

    @Synchronized fun evidenceDiagnostics(): LedgerDiagnostics? = evidence?.diagnostics()
    @Synchronized fun goalDiagnostics(): GoalDiagnostic? { worldSnapshot(); return goals?.diagnostic() }
    @Synchronized fun goalPredecessor(): GoalDiagnostic? = goals?.predecessor()
    @Synchronized fun schedulerDiagnostics(): SchedulerDiagnostic? = scheduler?.diagnostic()
    @Synchronized fun taskDiagnostics(): TaskDiagnostic? {
        if (synthetic != null) worldSnapshot()
        return task?.diagnostic()
    }

    @Synchronized fun verificationDiagnostics(): VerificationDiagnostic? {
        val d = verificationDiagnostic ?: return null
        val context = d.request?.context ?: d.audit?.context
        if (context == null || !admits(context.token) || task?.diagnostic()?.task != context) {
            verificationDiagnostic = null
            return null
        }
        return d
    }

    /** Only bounded deterministic metadata runs under this lock. No inference or output adapter. */
    @Synchronized internal fun evaluateVerification(request: VerificationRequest, cues: List<PhysicalCue>): Boolean {
        if (!admits(request.context.token) || task?.diagnostic()?.task != request.context ||
            task?.diagnostic()?.state != TaskState.VERIFICATION) return false
        val snapshot = worldSnapshot() ?: return false
        val diagnostic = verifier.evaluate(request, task?.diagnostic()?.verification, cues, snapshot, snapshot.evaluatedElapsedNs)
        verificationDiagnostic = diagnostic
        return taskEvent(request.context, TaskEvent.Verification(verifier.result(diagnostic)))
    }

    @Synchronized internal fun evaluateFinalAudit(request: FinalAuditRequest, cues: List<PhysicalCue>): Boolean {
        if (!admits(request.context.token) || task?.diagnostic()?.task != request.context ||
            task?.diagnostic()?.state != TaskState.FINAL_AUDIT) return false
        val snapshot = worldSnapshot() ?: return false
        val diagnostic = verifier.audit(request, task?.diagnostic()?.audit, cues, snapshot, snapshot.evaluatedElapsedNs)
        verificationDiagnostic = diagnostic
        return taskEvent(request.context, TaskEvent.Audit(verifier.auditResult(diagnostic)))
    }

    private fun revalidate(snapshot: WorldSnapshot) {
        // An experimental active task revalidates its exact action and certificate dependencies.
        // A new world revision alone does not revoke the goal needed to collect post-action evidence.
        val running = synthetic != null && goals?.diagnostic()?.status == GoalStatus.ACTIVATED
        if (!running) goals?.revalidate(snapshot)
        val active = task?.diagnostic()?.task
        if (running && active != null && active.token == current.token &&
            task?.apply(active, TaskEvent.Tick, snapshot, snapshot.evaluatedElapsedNs) == true)
            scheduler?.bindTask(null, snapshot.evaluatedElapsedNs)
    }

    @Synchronized internal fun taskEvent(context: TaskContext, event: TaskEvent): Boolean {
        if (synthetic == null || current.token != context.token || !admits(context.token) ||
            context.consent != cameraConsent(context.token) || goals?.diagnostic()?.ref != context.goal ||
            goals?.diagnostic()?.status != GoalStatus.ACTIVATED) return false
        val ledger = evidence ?: return false
        val now = nowNs()
        val snapshot = world?.refresh(ledger, now, current.token) ?: return false
        val engine = task ?: return false
        val changed = engine.apply(context, event, snapshot, now)
        if (changed) scheduler?.bindTask(engine.diagnostic().acquisition, now)
        return changed
    }

    /** Metadata evaluation only. Production policy remains unresolved, so this cannot dispatch native work. */
    @Synchronized fun schedulePerception(frame: SchedulerFrame?, resources: SchedulerResources): SchedulerDiagnostic? {
        val active = current.token ?: return scheduler?.diagnostic()
        val now = nowNs()
        if (!admits(active)) { scheduler?.invalidate(); return scheduler?.diagnostic() }
        val snapshot = if(scheduler?.diagnostic()?.policy == null) world?.snapshot() else worldSnapshot()
        if(snapshot == null) return scheduler?.diagnostic()
        val at = maxOf(now,snapshot.evaluatedElapsedNs)
        scheduler?.bind(goals?.diagnostic(),active,cameraConsent(active),at)
        val request = task?.diagnostic()?.acquisition
        if (synthetic != null && goals?.diagnostic()?.status == GoalStatus.ACTIVATED &&
            scheduler?.bindTask(request, at) != true) return scheduler?.diagnostic()
        return scheduler?.evaluate(snapshot,frame,resources,at)
    }
    @Synchronized fun submitGoal(text: String, category: TaskCategory = TaskCategory.BOUNDED_TABLETOP): GoalDiagnostic? {
        val active = current.token ?: return null
        if (!admits(active)) return goals?.diagnostic()
        return worldSnapshot()?.let {
            retireTask()
            goals?.receive(text,it,category)
        }
    }
    @Synchronized fun cancelGoal(ref: RevisionRef): GoalDiagnostic? {
        if(goals?.diagnostic()?.ref == ref) retireTask()
        return goals?.cancel(ref)
    }
    @Synchronized fun modifyGoal(ref: RevisionRef, text: String): GoalDiagnostic? {
        val active = current.token ?: return null
        if (!admits(active)) return goals?.diagnostic()
        return worldSnapshot()?.let {
            val previous = goals?.diagnostic()?.ref
            goals?.modify(ref,text,it).also { modified -> if (modified?.ref != previous) retireTask() }
        }
    }
    @Synchronized fun activateGoal(ref: RevisionRef): GoalDiagnostic? {
        val active = current.token ?: return null
        val authorized = admits(active)
        return worldSnapshot()?.let {
            val consent = cameraConsent(active)
            goals?.activate(ref,it,if (authorized && current.token == active) consent else null).also { result ->
                if (authorized && current.token == active)
                    task?.bind(result, active, consent, it.evaluatedElapsedNs)
            }
        }
    }
    @Synchronized fun validateGoal(ref: RevisionRef, expectedWorldRevision: Long,
        policies: Set<String>, bindings: Map<EntityRole,WorldObjectId>): GoalDiagnostic? {
        val active = current.token ?: return null
        val authorized = admits(active)
        val snapshot = worldSnapshot() ?: return null
        return goals?.validate(ref,expectedWorldRevision,snapshot,
            if (authorized) cameraConsent(active) else null,
            authorized && GoalSafetyPolicy.permits(TaskCategory.BOUNDED_TABLETOP),policies,bindings)
    }
    @Synchronized fun requestGoalScope(ref: RevisionRef, budget: BudgetPolicy?): GoalDiagnostic? {
        val active = current.token ?: return null
        return goals?.requestScope(ref, if(admits(active)) cameraConsent(active) else null,
            budget,nowNs())
    }
    @Synchronized fun evidenceForObservation(observationId: String): List<EvidenceRecord> =
        evidence?.observation(observationId).orEmpty()

    @Synchronized fun pause(reason: ControlMessage = ControlMessage.PAUSED): CaptureSnapshot {
        if (current.state in setOf(CaptureState.READY, CaptureState.CAPTURING)) {
            verificationDiagnostic = null
            generation = Math.addExact(generation, 1)
            current = CaptureSnapshot(CaptureState.PAUSED, token(), reason)
            goals?.pause(token())
            scheduler?.invalidate()
            task?.fence(TaskState.SUSPENDED, when (reason) {
                ControlMessage.PERMISSION_REQUIRED -> if (consent) TaskFailure.PERMISSION_LOST else TaskFailure.CONSENT_REVOKED
                ControlMessage.CAPTURE_EXPIRED -> TaskFailure.TIMEOUT
                else -> TaskFailure.CANCELLED
            }, nowNs())
        }
        return current
    }

    @Synchronized fun resume(): CaptureSnapshot {
        if (current.state == CaptureState.PAUSED && foreground) {
            // Resume returns to readiness. Camera needs new explicit consent, never automatic capture.
            consent = false
            current = current.copy(state = CaptureState.READY, message = ControlMessage.SESSION_READY)
            goals?.resume(token())
        }
        return current
    }

    @Synchronized fun stop(): CaptureSnapshot {
        verificationDiagnostic = null
        generation = Math.addExact(generation, 1)
        consent = false
        task?.fence(TaskState.TERMINATED, TaskFailure.CANCELLED, nowNs())
        goals?.delete()
        scheduler?.close()
        scheduler = null
        goals = null
        world?.delete()
        world = null
        evidence?.delete()
        evidence = null
        if (current.state != CaptureState.FAULT) current = CaptureSnapshot(message = ControlMessage.ENDED)
        return current
    }

    @Synchronized fun deleteSession(): CaptureSnapshot = stop().also { task = null }

    @Synchronized fun revokeCameraConsent(): CaptureSnapshot {
        consent = false
        return pause(ControlMessage.PERMISSION_REQUIRED)
    }

    @Synchronized fun fail(token: CaptureToken, cleanup: Boolean = false): CaptureSnapshot {
        if (cleanup) return cleanupFailed()
        if (current.token != token) return current
        verificationDiagnostic = null
        generation = Math.addExact(generation, 1)
        consent = false
        current = CaptureSnapshot(
            CaptureState.PAUSED, token(), ControlMessage.CAMERA_UNAVAILABLE,
        )
        goals?.pause(token())
        scheduler?.invalidate()
        task?.fence(TaskState.SUSPENDED, TaskFailure.SENSOR_FAULT, nowNs())
        return current
    }

    @Synchronized fun cleanupFailed(): CaptureSnapshot {
        verificationDiagnostic = null
        generation = Math.addExact(generation, 1)
        consent = false
        task?.fence(TaskState.TERMINATED, TaskFailure.SENSOR_FAULT, nowNs())
        goals?.delete()
        scheduler?.close()
        scheduler = null
        goals = null
        world?.delete()
        world = null
        evidence?.delete()
        evidence = null
        current = CaptureSnapshot(CaptureState.FAULT, token(), ControlMessage.CLEANUP_FAILED)
        return current
    }

    /** Closed vocabulary only: generated text and physical instructions have no output route. */
    @Synchronized fun authorizedStatus(): ControlMessage = current.message

    fun rejectTask(category: TaskCategory): TaskRejection = when (category) {
        TaskCategory.BOUNDED_TABLETOP -> TaskRejection.IMPLEMENTATION_UNAVAILABLE
        else -> TaskRejection.PROHIBITED
    }

    private fun token() = CaptureToken(namespace, counter, generation)
    private fun cameraConsent(token: CaptureToken) = ConsentContext("local-camera-consent", token.generation)
    private fun retireTask() {
        verificationDiagnostic = null
        scheduler?.invalidate()
        if (task?.diagnostic()?.goal != null) task?.fence(TaskState.CANCELLED, TaskFailure.CANCELLED, nowNs())
    }
}
