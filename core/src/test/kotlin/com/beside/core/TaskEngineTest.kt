package com.beside.core

import com.beside.core.evidence.*
import com.beside.core.goals.*
import com.beside.core.ocr.*
import com.beside.core.safety.*
import com.beside.core.scheduler.*
import com.beside.core.tasks.*
import com.beside.core.tracking.*
import com.beside.core.world_model.*
import com.beside.core.verification.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

private val limits = TaskLimits(12, 2, 24, 12, 6, 3, 3, 10000, 120)
private val refs = TaskPolicyRefs("test-time-v1", "test-retry-v1", "test-recovery-v1", "test-verification-v1",
    "test-safety-v1", "synthetic-current-v1", "fixture-camera")
internal class Authority(override val limits: TaskLimits = com.beside.core.limits) : SyntheticTaskAuthority {
    override val refs = com.beside.core.refs
    var block: TaskFailure? = null
    var allow = true
    override fun preconditionFailure(step: TaskStep, world: WorldSnapshot) = block
    override fun permitsCommunication(candidate: InstructionCandidate, world: WorldSnapshot) = allow
    override fun permitsRetry(step: TaskStep, world: WorldSnapshot, captures: List<EvidenceCapture>) = allow
}
private val goalAuthority = object : SyntheticGoalAuthorization {
    override fun permits(spec: GoalSpec, world: WorldSnapshot) = true
}

internal class Run(val family: String = "PACK-A", val auth: Authority = Authority(), install: Boolean = true) {
    val token = EvidenceFixtures.token
    val session = EvidenceSession(token)
    val consent = ConsentContext("fixture", 1)
    val requirements = GoalCompiler.compile(family).requirements!!
    val engine = TaskEngine(session, 100, if (install) auth else null)
    var now = 200L
    var world = WorldSnapshot(1, now, 0, emptyMap(), emptyList(), emptyMap(),
        WorldDelta(0, 1, emptyList(), emptyList()), 512, 2048, false, 0)
    val bindings = requirements.roles.withIndex().associate { (i, role) -> role to WorldObjectId(session, i + 1L) }
    val active: GoalDiagnostic
    val state get() = engine.diagnostic()
    val ctx get() = state.task!!
    val step get() = state.step!!
    val roles get() = listOf(step.postcondition.item.role, step.postcondition.destination.role)
    val trace = mutableListOf<String>()
    val timings = mutableListOf<Long>()

    init {
        observe("initial", requirements.roles, 100, initial = true)
        val manager = GoalManager(token, goalAuthority)
        val g = manager.receive(family, world)!!
        assertEquals(GoalStatus.VALIDATED, manager.validate(g.ref, world.revision, world, consent, true,
            requirements.policies.toSet(), bindings)!!.status)
        active = manager.activate(g.ref, world, consent)!!
        assertTrue(engine.bind(active, token, consent, now))
    }

    fun observe(name: String, roles: List<EntityRole> = this.roles, captured: Long = now - 1,
        initial: Boolean = false, clock: String = refs.observationClock): List<EvidenceId> {
        val c = EvidenceCapture(token, name, captured, clock, now, null)
        val objects = world.objects.toMutableMap()
        val a = world.assessments.toMutableMap()
        val ids = arrayListOf<EvidenceId>()
        val (clazz, geometry) = EvidenceFixtures.normalize(c)
        for (role in roles) {
            val oid = bindings.getValue(role)
            fun fact(template: EvidenceDraft, suffix: String, predicate: EvidencePredicate, value: EvidenceValue): SupportedCandidate {
                val id = template.id.copy(producerKey = "${oid.sequence}-$suffix", predicate = predicate)
                // This fixture has annotated adequacy, not camera-extracted quality metrics.
                val draft = template.copy(id = id, value = value, observationQuality = null)
                val assessment = WorldPredicateAssessment(id, Applicability.CURRENT, value, emptyList(), emptyList(),
                    emptyList(), refs.freshness)
                a[id] = assessment
                ids += id
                return SupportedCandidate(EvidenceRecord(draft, now, 10000, a.size.toLong(), Eligibility.UNKNOWN), assessment)
            }
            val text = fact(clazz, "label", EvidencePredicate.LABEL_TEXT, EvidenceValue.Text(role.label))
            val category = requirements.evidence.singleOrNull { it.subject == role && it.kind == RequirementKind.CATEGORY_TEXT }
                ?.expectedText?.let { fact(clazz, "category", EvidencePredicate.LABEL_TEXT, EvidenceValue.Text(it)) }
            val previous = objects[oid]
            val box = if (initial) fact(geometry, "box", EvidencePredicate.BBOX, geometry.value!!) else previous?.currentGeometry
            val labels = listOfNotNull(text, category)
            objects[oid] = ObjectState(oid, listOf(clazz.subject), emptyList(), emptyList(), previous?.text.orEmpty() + labels,
                box, box, TrackVisibility.VISIBLE, TrackLifecycle.CONFIRMED, IdentityStatus.UNVERIFIED, emptyList(),
                (previous?.evidence.orEmpty() + labels.map { it.record.evidence.id } + listOfNotNull(box?.record?.evidence?.id)).distinct())
        }
        world = world.copy(revision = world.revision + 1, objects = objects, assessments = a)
        return ids
    }

    fun event(event: TaskEvent, context: TaskContext = ctx, fresh: Boolean = true): Boolean {
        ++now
        if (fresh) world = world.copy(evaluatedElapsedNs = now)
        val started = System.nanoTime()
        val accepted = engine.apply(context, event, world, now)
        timings.add(System.nanoTime() - started)
        trace.add("${event::class.simpleName},$accepted,${state.state},${state.failure},${state.verifiedSteps}")
        return accepted
    }
    fun send(event: TaskEvent) = assertTrue(event.toString(), event(event))
    fun ready(): InstructionCandidate {
        send(TaskEvent.Evaluate); send(TaskEvent.Prepare)
        return state.candidate!!
    }
    fun accepted(): DeliveryIdentity {
        send(TaskEvent.Authorization(ready(), true, 1))
        val id = DeliveryIdentity(ctx, 1)
        send(TaskEvent.Delivery(id, DeliveryPhase.ACCEPTED, now))
        return id
    }
    fun delivered(): VerificationRequest {
        val id = accepted()
        assertFalse(event(TaskEvent.Delivery(id, DeliveryPhase.COMPLETED, now)))
        send(TaskEvent.Delivery(id, DeliveryPhase.START_COMMITTED, now + 1))
        send(TaskEvent.Delivery(id, DeliveryPhase.STARTED, now))
        send(TaskEvent.Delivery(id, DeliveryPhase.COMPLETED, now))
        return state.verification!!
    }
    fun views(): List<EvidenceId> {
        now += 4
        val first = observe("step-${ctx.attempt}-view1")
        now += 4
        return first + observe("step-${ctx.attempt}-view2")
    }
    val cueSource = SyntheticCueSource("individual-annotations-v1")
    val verifier = PhysicalVerifier(ExperimentalVerificationPolicy(refs.verification, refs.freshness,
        refs.observationClock, 10000), cueSource)
    fun cues(request: VerificationRequest, ids: List<EvidenceId>): List<PhysicalCue> {
        val records = PhysicalVerifier.records(world)
        val groups = ids.groupBy { records.getValue(it).evidence.capture }
        val first = groups.keys.minBy { it.captureNs }
        return groups.flatMap { (capture, support) ->
            PhysicalVerifier.physical.map { kind -> cueSource.annotate(kind, request.step.postcondition,
                capture, support.map { CueDependency(it, DependencyRole.CURRENT) }, 10000,
                if (kind in setOf(CueKind.INFORMATIVE_VIEW,CueKind.PHYSICAL_CONTINUITY,CueKind.SCENE_CORRESPONDENCE))
                    first.observationId else null,
                if (kind == CueKind.INFORMATIVE_VIEW) CueKind.BELOW_RIM else null) }
        }
    }
    fun evaluation(request: VerificationRequest, ids: List<EvidenceId>, annotations: List<PhysicalCue> = cues(request,ids)) =
        verifier.evaluate(request, state.verification, annotations, world.copy(evaluatedElapsedNs = now), now)
    fun verified(request: VerificationRequest, ids: List<EvidenceId>) =
        verifier.result(evaluation(request,ids)) as VerificationResult.Verified

    fun place(): VerificationResult.Verified {
        val request = delivered()
        val ids = views()
        send(TaskEvent.LaunchVerification(request, ids))
        val result = verified(request, ids)
        send(TaskEvent.Verification(result))
        assertFalse(event(TaskEvent.Verification(result)))
        send(TaskEvent.Advance)
        return result
    }
    fun prepareAudit(): FinalAuditRequest {
        repeat(requirements.placements.size) { place() }
        return state.audit!!
    }
    fun auditResult(audit: FinalAuditRequest, omit: EntityRole? = null): FinalAuditResult.Verified {
        now += 4
        val ids = observe("overview", requirements.roles.filter { it != omit })
        val annotations = auditCues(audit,ids)
        val diagnostic = verifier.audit(audit, state.audit, annotations, world.copy(evaluatedElapsedNs = now), now)
        val result = verifier.auditResult(diagnostic)
        // Deliberately malformed input remains a rejection test; it carries no verifier seal.
        return result as? FinalAuditResult.Verified ?: FinalAuditResult.Verified(audit,audit.policy,
            audit.mandatory.map { PredicateCoverage(it,ids) },true)
    }
    fun auditCues(audit: FinalAuditRequest, ids: List<EvidenceId>): List<PhysicalCue> {
        val records = PhysicalVerifier.records(world)
        return audit.placements.flatMap { certificate ->
            val placement = certificate.request.step.postcondition
            val support = ids.filter { id -> id in world.objects.getValue(placement.item.id).evidence ||
                id in world.objects.getValue(placement.destination.id).evidence }
            PhysicalVerifier.auditCues.map { kind -> cueSource.annotate(kind, placement,
                records.getValue(ids.first()).evidence.capture,
                support.map { CueDependency(it, DependencyRole.CURRENT) }, 10000,
                certificate.observations.last().observationId) }
        }
    }
    fun setApplicability(id: EvidenceId, value: Applicability) {
        world = world.copy(assessments = world.assessments + (id to world.assessments.getValue(id).copy(applicability = value)))
    }
}

class TaskEngineTest {
    @Test fun exactGraphsAndInvalidBindings() {
        val pack = Run()
        val sort = Run("SORT-B")
        val p = TaskCompiler.compile(pack.active.spec!!, refs)!!
        val s = TaskCompiler.compile(sort.active.spec!!, refs)!!
        assertEquals(listOf("NOTEBOOK R1", "POUCH C1"), p.steps.map { it.postcondition.item.role.label })
        assertTrue(p.steps.all { it.postcondition.destination.role.label == "BOX B" })
        assertEquals(listOf("A1", "A2", "A3", "B1", "B2", "B3").map { "CARD $it" },
            s.steps.map { it.postcondition.item.role.label })
        assertEquals(List(3) { "TRAY A" } + List(3) { "TRAY B" }, s.steps.map { it.postcondition.destination.role.label })
        assertEquals(sort.requirements.completion, s.steps.flatMap { it.completion })
        assertEquals(listOf(null, 1, 2, 3, 4, 5), s.steps.map { it.previous?.ordinal })
        assertThrows(UnsupportedOperationException::class.java) { (s.steps as MutableList).clear() }
        assertEquals(GoalFailure.PROHIBITED, GoalCompiler.compile("PACK-A", TaskCategory.NAVIGATION).failure)
        val bad = GoalSpec(pack.active.ref, pack.token, pack.consent, pack.world.revision, pack.requirements,
            pack.active.spec.bindings.map { it.copy(objectId = p.steps.first().postcondition.item.id) })
        assertNull(TaskCompiler.compile(bad, refs))
        val category = sort.world.objects.getValue(sort.step.postcondition.item.id).text.last()
        sort.setApplicability(category.record.evidence.id, Applicability.EXPIRED)
        sort.send(TaskEvent.Evaluate)
        assertTrue(sort.state.acquisition!!.requirements.any { it.expectedText == "CATEGORY A" })
    }

    @Test fun missingPolicyForeignAndStaleContextCannotSpend() {
        val blocked = Run(install = false)
        assertEquals(TaskFailure.POLICY_UNRESOLVED, blocked.state.failure)
        assertFalse(blocked.event(TaskEvent.Evaluate))
        val r = Run()
        assertFalse(r.event(TaskEvent.Evaluate, r.ctx.copy(token = r.token.copy(session = 99))))
        assertFalse(r.event(TaskEvent.Evaluate, fresh = false))
        assertFalse(r.event(TaskEvent.Advance))
        assertEquals(limits.acquisition, r.state.remaining[AttemptKind.ACQUISITION])
        r.send(TaskEvent.Evaluate)
        assertEquals(TaskState.DECISION_READY, r.state.state)
        assertFalse(r.event(TaskEvent.Evaluate))
    }

    @Test fun deliveryRequiresActualStartAndConsumesOnce() {
        val r = Run()
        val id = r.accepted()
        assertNull(r.state.verification)
        assertFalse(r.event(TaskEvent.Delivery(id, DeliveryPhase.STARTED, r.now)))
        r.send(TaskEvent.Delivery(id, DeliveryPhase.START_COMMITTED, r.now + 1))
        assertFalse(r.event(TaskEvent.Delivery(id, DeliveryPhase.START_COMMITTED, r.now + 1)))
        assertEquals(limits.physical - 1, r.state.remaining[AttemptKind.PHYSICAL])
        assertNull(r.state.verification)
        val denied = Run()
        val candidate = denied.ready()
        denied.auth.allow = false
        denied.send(TaskEvent.Authorization(candidate, true, 1))
        assertEquals(TaskFailure.AUTHORIZATION_DENIED, denied.state.failure)
    }

    @Test fun interruptedDeliveryRequiresReobservationAndChargesRecovery() {
        val r = Run()
        val id = r.accepted()
        r.send(TaskEvent.QueryDelivery)
        assertFalse(r.event(TaskEvent.QueryDelivery))
        r.send(TaskEvent.Delivery(id, DeliveryPhase.START_COMMITTED, r.now + 1))
        r.send(TaskEvent.Delivery(id, DeliveryPhase.UNKNOWN, r.now))
        assertEquals(TaskState.UNKNOWN, r.state.state)
        assertEquals(DeliveryPhase.UNKNOWN, r.state.delivery)
        assertFalse(r.event(TaskEvent.Recover()))
        assertFalse(r.event(TaskEvent.Prepare))
        r.now += 4
        val ids = r.observe("recovery-new")
        val old = r.ctx
        r.send(TaskEvent.Recover(ids))
        assertNotEquals(old, r.ctx)
        assertEquals(limits.recovery - 1, r.state.remaining[AttemptKind.RECOVERY])
    }

    @Test fun verificationBindsPostconditionActualCaptureClockAndDiversity() {
        val r = Run()
        val request = r.delivered()
        val old = r.observe("late-old", captured = request.delivery.completed.completedNs)
        assertFalse(r.event(TaskEvent.LaunchVerification(request, old)))
        val wrongClock = r.observe("different-clock", clock = "foreign-clock")
        assertFalse(r.event(TaskEvent.LaunchVerification(request, wrongClock)))
        val ids = r.views()
        assertFalse(r.event(TaskEvent.LaunchVerification(request, ids.take(1))))
        r.send(TaskEvent.LaunchVerification(request, ids))
        val good = r.verified(request, ids)
        val wrong = VerificationResult.Verified(request, request.policy,
            r.step.postcondition.copy(destination = r.step.postcondition.item), good.coverage, good.expiresNs, true)
        assertFalse(r.event(TaskEvent.Verification(wrong)))
        r.send(TaskEvent.Verification(good))
        assertEquals(1, r.state.verifiedSteps)
        assertFalse(r.event(TaskEvent.Verification(good)))
    }

    @Test fun schedulerBindsTaskAndRejectsLateReceiptOfOldFrame() {
        val r = Run()
        val req = r.delivered()
        r.send(TaskEvent.RequestObservation)
        val request = r.state.acquisition!!
        val scheduler = PerceptionScheduler(r.session, ExperimentalSchedulerPolicy())
        assertTrue(scheduler.bind(r.active, r.token, r.consent, r.now))
        assertTrue(scheduler.bindTask(request, r.now))
        val resources = SchedulerResources(true,true,0,false,true,ResourceOrigin.SIMULATED)
        val rois = request.requirements.associate { it.role to PixelRegion(1,1,10,10) }
        val old = EvidenceCapture(r.token, "old-buffer", req.delivery.completed.completedNs, refs.observationClock, r.now, null)
        fun evaluate(capture: EvidenceCapture) = scheduler.evaluate(r.world,
            SchedulerFrame(capture, true, r.now + 60, rois), resources, r.now)
        assertTrue(evaluate(old).decisions.filter { it.operation != null }.all { it.blocker == Blocker.DIVERSITY })
        assertTrue(evaluate(old).decisions.filter { it.requirement.need == Need.PHYSICAL_CONTAINMENT }
            .all { it.operation == null && it.jobId == null && it.blocker == Blocker.UNSUPPORTED })
        assertTrue(evaluate(old.copy(observationId = "fresh", captureNs = r.now)).decisions.any { it.jobId != null })
        val job = scheduler.reserve(r.now, resources)!!
        assertSame(request, job.taskRequest)
        assertEquals(r.ctx.task, job.evidenceContext.task)
        assertEquals(r.ctx.step, job.taskSource!!.step)
        assertEquals(r.ctx.attempt, job.taskSource!!.attempt)
        assertFalse(scheduler.bindTask(null, r.now))
        assertFalse(scheduler.dispatch(job, r.world, r.now))
        assertEquals(0, scheduler.diagnostic().consumed)
    }

    @Test fun budgetSurvivesGoalRevisionAndTimeoutFencesLateWork() {
        val r = Run(auth = Authority(limits.copy(physical = 1)))
        r.place()
        r.send(TaskEvent.Evaluate); r.send(TaskEvent.Prepare)
        assertEquals(TaskFailure.RETRY_EXHAUSTED, r.state.failure)
        val old = r.ctx
        val spec = r.active.spec!!
        val ref = spec.ref.copy(revision = 2)
        val replacement = GoalSpec(ref, r.token, r.consent, r.world.revision, spec.requirements, spec.bindings)
        assertTrue(r.engine.bind(GoalDiagnostic(ref, GoalStatus.ACTIVATED, spec.requirements, null, replacement, emptyList()),
            r.token, r.consent, r.now))
        assertFalse(r.event(TaskEvent.Advance, old))
        assertEquals(0, r.state.remaining[AttemptKind.PHYSICAL])
        val late = Run()
        val request = late.delivered()
        val ids = late.views()
        late.now = request.expiresNs
        assertFalse(late.event(TaskEvent.LaunchVerification(request, ids)))
        late.send(TaskEvent.Tick)
        assertEquals(TaskFailure.TIMEOUT, late.state.failure)
        assertNull(late.state.verification)
    }

    @Test fun failedAuditRecoveryDoesNotRepeatCertifiedPlacement() {
        val r = Run()
        val audit = r.prepareAudit()
        r.send(TaskEvent.Audit(FinalAuditResult.Unresolved(audit, TaskFailure.UNOBSERVABLE)))
        assertFalse(r.event(TaskEvent.Recover()))
        r.now += 4
        val scene = r.observe("audit-recovery", r.requirements.roles)
        r.send(TaskEvent.Recover(scene))
        assertEquals(TaskState.STEP_COMPLETE, r.state.state)
        r.send(TaskEvent.Advance)
        val secondAudit = r.state.audit!!
        assertNotSame(audit, secondAudit)
        assertEquals(r.requirements.placements.size, secondAudit.placements.size)
        assertEquals(limits.physical - r.requirements.placements.size, r.state.remaining[AttemptKind.PHYSICAL])
        assertFalse(r.event(TaskEvent.Audit(FinalAuditResult.Unresolved(audit, TaskFailure.UNOBSERVABLE))))
        r.send(TaskEvent.Audit(r.auditResult(secondAudit)))
        assertEquals(TaskState.COMPLETED, r.state.state)
    }

    @Test fun newGeometryCannotSilentlyTransferEarlierSceneCertificate() {
        val r = Run()
        val audit = r.prepareAudit()
        val first = audit.placements.first()
        val item = first.request.step.postcondition.item
        val original = r.world.objects.getValue(item.id)
        val originalGeometry = original.currentGeometry!!.record.evidence.id
        val visibleLabels = original.text
        r.now += 4
        r.observe("relocated", listOf(item.role), initial = true)
        r.setApplicability(originalGeometry, Applicability.INVALIDATED)
        assertNotEquals(originalGeometry, r.world.objects.getValue(item.id).currentGeometry!!.record.evidence.id)
        assertTrue(visibleLabels.all { r.world.assessments[it.record.evidence.id]?.applicability == Applicability.CURRENT })
        r.send(TaskEvent.Audit(r.auditResult(audit)))
        assertEquals(TaskState.UNKNOWN, r.state.state)
        assertEquals(0, r.state.verifiedSteps)
        assertEquals(first.request.context.step, r.ctx.step)
    }

    @Test fun ownerFencesBothOrderingsOfDeliveryRace() {
        for (control in listOf("pause", "permission", "consent", "fault", "stop", "delete", "replace", "edit", "cancel")) {
            for (deliveryFirst in listOf(false, true)) ownerRace(control, deliveryFirst)
        }
    }

    private fun ownerRace(control: String, deliveryFirst: Boolean) {
        val now = 200L
        val freshness = object : FreshnessPolicy {
            override val reference = refs.freshness
            override fun assess(record: EvidenceRecord, atElapsedNs: Long) = Applicability.CURRENT
        }
        val boundary = SessionBoundary({ now }, DevelopmentCapturePolicy(), "task-owner",
            SyntheticSessionPolicies(goalAuthority, Authority(), freshness, ExperimentalSchedulerPolicy()))
        val token = boundary.start().token!!
        boundary.permissions(true); boundary.foreground(true); boundary.enableCamera(true)
        val requirements = GoalCompiler.compile("PACK-A").requirements!!
        for ((index, role) in requirements.roles.withIndex()) {
            val capture = EvidenceFixtures.capture("owner-$index", now - 10, token)
            val detector = EvidenceFixtures.detections(capture, 10000)
            val key = TrackingInputs.candidateId(detector.detections.single())
            val track = TrackCandidateState(TrackId(token, index + 1L, "fixture-track"),
                TrackLifecycle.CONFIRMED, TrackVisibility.VISIBLE, EvidenceFixtures.box, null, capture.captureNs,
                listOf(ObservationLink(capture.observationId, key)), setOf(TrackUncertainty.IDENTITY_UNVERIFIED))
            val tracking = EvidenceNormalizer.tracking(capture, detector,
                TrackingResult.Candidates(detector.observation, listOf(track), emptyList(), "task-fixture"), null)
                as NormalizedEvidence.Batch
            val ocrRequest = OcrRequest("ocr-$index", OcrObservation(capture.observationId, token,
                capture.captureNs, capture.captureClockDomain, capture.receivedElapsedNs), 80, 80,
                PixelRegion(0,0,80,80), 0, 10000, true, listOf(OcrObjectRegion(key, capture.observationId, EvidenceFixtures.box)))
            val text = OcrTextCandidate(role.label, null, null, listOf(key), emptySet())
            val ocr = EvidenceNormalizer.ocr(capture,
                OcrResult.Candidates(ocrRequest, now - 1, listOf(text), emptySet()), null) as NormalizedEvidence.Batch
            assertNull(boundary.admitEvidence(token, NormalizedEvidence.Batch(capture,
                EvidenceFixtures.normalize(capture, detector) + tracking.records + ocr.records)) { true }.rejection)
        }
        val goal = boundary.submitGoal("PACK-A")!!
        val world = boundary.worldSnapshot()!!
        val binding = goal.resolution!!.candidates.associate { it.role to it.objectId }
        assertEquals(GoalStatus.VALIDATED, boundary.validateGoal(goal.ref, world.revision, requirements.policies.toSet(), binding)!!.status)
        assertEquals(GoalStatus.ACTIVATED, boundary.activateGoal(goal.ref)!!.status)
        val ctx = boundary.taskDiagnostics()!!.task!!
        assertTrue(boundary.taskEvent(ctx, TaskEvent.Evaluate))
        assertTrue(boundary.taskEvent(ctx, TaskEvent.Prepare))
        val candidate = boundary.taskDiagnostics()!!.candidate!!
        assertTrue(boundary.taskEvent(ctx, TaskEvent.Authorization(candidate, true, 12)))
        val id = DeliveryIdentity(ctx, 12)
        assertTrue(boundary.taskEvent(ctx, TaskEvent.Delivery(id, DeliveryPhase.ACCEPTED, now)))
        val claim = TaskEvent.Delivery(id, DeliveryPhase.START_COMMITTED, now)
        val completed = TaskEvent.Delivery(id, DeliveryPhase.COMPLETED, now)
        if (deliveryFirst) {
            assertTrue(boundary.taskEvent(ctx, claim))
            assertTrue(boundary.taskEvent(ctx, TaskEvent.Delivery(id, DeliveryPhase.STARTED, now)))
            assertTrue(boundary.taskEvent(ctx, completed))
            assertNotNull(boundary.taskDiagnostics()!!.verification)
        }
        val pendingVerification = boundary.taskDiagnostics()?.verification
        when (control) {
            "pause" -> boundary.pause()
            "permission" -> boundary.permissions(false)
            "consent" -> boundary.revokeCameraConsent()
            "fault" -> boundary.fail(token)
            "stop" -> boundary.stop()
            "delete" -> boundary.deleteSession()
            "replace" -> boundary.submitGoal("SORT-B")
            "edit" -> boundary.modifyGoal(goal.ref, "PACK-A")
            else -> boundary.cancelGoal(goal.ref)
        }
        pendingVerification?.let { assertFalse(boundary.evaluateVerification(it, emptyList())) }
        assertNull(boundary.verificationDiagnostics())
        assertFalse(boundary.taskEvent(ctx, claim))
        assertFalse(boundary.taskEvent(ctx, completed))
        assertNull(boundary.taskDiagnostics()?.verification)
        if (control == "delete") assertNull(boundary.taskDiagnostics())
        if (control == "pause") {
            assertEquals(TaskState.SUSPENDED, boundary.taskDiagnostics()!!.state)
            assertEquals(limits.physical - if (deliveryFirst) 1 else 0, boundary.taskDiagnostics()!!.remaining[AttemptKind.PHYSICAL])
            assertEquals(CaptureState.READY, boundary.resume().state)
            assertFalse(boundary.taskEvent(ctx, TaskEvent.Evaluate))
        }
    }
    @Test fun deterministicReplay() {
        val output = System.getenv("BESIDE_TASK_REPLAY")
        val rows = mutableListOf("family,scenario,repetition,ordinal,event,accepted,state,failure,verified,elapsed_ns")
        val construction = mutableListOf("family,repetition,construction_ns")
        val scenarios = listOf("success", "missing", "distractor", "duplicate", "wrong-destination", "stale-world",
            "camera-movement", "delayed-result", "contradiction", "interrupted", "unknown", "exhaustion",
            "invalidated-placement", "failed-audit", "cancellation", "lost-track", "poor-quality")
        for (family in listOf("PACK-A", "SORT-B")) {
            for (scenario in scenarios) {
                var baseline: List<String>? = null
                repeat(if (output == null) 2 else 20) { repetition ->
                    val max = if (scenario == "exhaustion") limits.copy(physical = 0) else limits
                    val r = Run(family, Authority(max))
                    if (scenario == "success") {
                        val start = System.nanoTime()
                        checkNotNull(TaskCompiler.compile(r.active.spec!!, refs))
                        construction.add("$family,$repetition,${System.nanoTime() - start}")
                    }
                    disturb(r, scenario)
                    if (baseline == null) baseline = r.trace.toList()
                    assertEquals("$family $scenario", baseline, r.trace)
                    r.trace.forEachIndexed { i, line -> rows.add("$family,$scenario,$repetition,$i,$line,${r.timings[i]}") }
                }
            }
        }
        if (output != null) {
            val directory = File(output)
            check(directory.isDirectory || directory.mkdirs())
            directory.resolve("transitions.csv").writeText(rows.joinToString("\n", postfix = "\n"))
            directory.resolve("construction.csv").writeText(construction.joinToString("\n", postfix = "\n"))
        }
    }

    private fun disturb(r: Run, scenario: String) {
        val item = r.step.postcondition.item.id
        val obj = r.world.objects.getValue(item)
        when (scenario) {
            "success", "invalidated-placement", "failed-audit" -> {
                val request = r.prepareAudit()
                val result = r.auditResult(request, if (scenario == "failed-audit") r.requirements.placements.last().item else null)
                if (scenario == "invalidated-placement") r.setApplicability(request.placements.first().dependencies.first(), Applicability.INVALIDATED)
                if (scenario == "failed-audit") assertFalse(r.event(TaskEvent.Audit(result)))
                else r.send(TaskEvent.Audit(result))
                assertEquals(when (scenario) {
                    "success" -> TaskState.COMPLETED
                    "failed-audit" -> TaskState.FINAL_AUDIT
                    else -> TaskState.UNKNOWN
                }, r.state.state)
                if (scenario == "invalidated-placement") {
                    assertEquals(0, r.state.verifiedSteps)
                    assertEquals(StepId(1), r.ctx.step)
                }
            }
            "missing", "distractor", "duplicate", "contradiction", "lost-track", "poor-quality" -> {
                val id = item.copy(sequence = 99)
                fun objects(values: Map<WorldObjectId,ObjectState>) { r.world = r.world.copy(objects = values) }
                when (scenario) {
                    "missing" -> objects(r.world.objects - item)
                    "distractor" -> objects(r.world.objects - item + (id to obj.copy(id = id, text = emptyList())))
                    "duplicate" -> objects(r.world.objects + (id to obj.copy(id = id)))
                    "lost-track" -> objects(r.world.objects + (item to obj.copy(currentGeometry = null,
                        lifecycle = TrackLifecycle.LOST, visibility = TrackVisibility.NOT_VISIBLE)))
                    "poor-quality" -> r.auth.block = TaskFailure.POOR_QUALITY
                    else -> r.setApplicability(obj.text.first().record.evidence.id, Applicability.CONTRADICTED)
                }
                r.send(TaskEvent.Evaluate)
                assertNull(r.state.candidate)
                if (scenario in listOf("duplicate", "contradiction")) assertEquals(TaskState.CLARIFICATION, r.state.state)
                else {
                    assertNotNull(r.state.acquisition)
                    assertFalse(r.event(TaskEvent.Evaluate))
                }
            }
            "stale-world" -> assertFalse(r.event(TaskEvent.Evaluate, fresh = false))
            "camera-movement" -> {
                val id = r.accepted()
                r.setApplicability(obj.currentGeometry!!.record.evidence.id, Applicability.INVALIDATED)
                r.send(TaskEvent.Delivery(id, DeliveryPhase.START_COMMITTED, r.now + 1))
                assertEquals(TaskState.RECOVERY, r.state.state)
                assertEquals(limits.physical, r.state.remaining[AttemptKind.PHYSICAL])
            }
            "interrupted" -> {
                val id = r.accepted()
                r.send(TaskEvent.Delivery(id, DeliveryPhase.START_COMMITTED, r.now + 1))
                r.send(TaskEvent.Delivery(id, DeliveryPhase.UNKNOWN, r.now))
                assertFalse(r.event(TaskEvent.Recover()))
            }
            "wrong-destination", "unknown", "delayed-result" -> {
                val request = r.delivered()
                val ids = r.views()
                r.send(TaskEvent.LaunchVerification(request, ids))
                if (scenario == "delayed-result") {
                    val result = r.verified(request, ids)
                    r.now = request.expiresNs
                    assertFalse(r.event(TaskEvent.Verification(result)))
                    r.send(TaskEvent.Tick)
                } else r.send(TaskEvent.Verification(VerificationResult.Unresolved(request,
                    if (scenario == "unknown") TaskFailure.UNOBSERVABLE else TaskFailure.WRONG_DESTINATION)))
                assertEquals(TaskState.UNKNOWN, r.state.state)
            }
            "exhaustion" -> {
                r.send(TaskEvent.Evaluate); r.send(TaskEvent.Prepare)
                assertEquals(TaskState.ABSTAIN, r.state.state)
            }
            "cancellation" -> {
                val id = r.accepted()
                r.engine.fence(TaskState.CANCELLED, TaskFailure.CANCELLED, r.now)
                assertFalse(r.event(TaskEvent.Delivery(id, DeliveryPhase.START_COMMITTED, r.now + 1), id.context))
            }
        }
    }
}
