package com.beside.core

import com.beside.core.evidence.*
import com.beside.core.goals.*
import com.beside.core.intervention.*
import com.beside.core.ocr.*
import com.beside.core.safety.*
import com.beside.core.scheduler.*
import com.beside.core.tasks.*
import com.beside.core.tracking.*
import com.beside.core.verification.*
import com.beside.core.world_model.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal val proPreferences = InterventionPreferences(InterventionFrequency.RESPONSIVE,
    setOf(InterventionModality.ASK, InterventionModality.SPEAK, InterventionModality.EARCON), true)

internal fun proPolicy(authority: Authority, maxCandidates: Int = 30, maxCauses: Int = 30) =
    ExperimentalInterventionPolicy("pro-fixture-rules-v1", authority.refs.observationClock, authority.refs.freshness,
        cooldownNs = 10, candidateLifetimeNs = 45, maxCandidates = maxCandidates, maxCauses = maxCauses, maxBatch = 8)

internal class ProReplay(private val run: Run = Run("SORT-B"), preferences: InterventionPreferences = proPreferences,
    maxCandidates: Int = 30, maxCauses: Int = 30) {
    val source = SyntheticInterventionSource("reviewed-fixture-observations")
    val config = proPolicy(run.auth, maxCandidates, maxCauses)
    val policy = InterventionPolicy(config, source, preferences)
    val initialNs = run.now
    val placement get() = run.step.postcondition
    val target get() = placement.item.id
    val destination get() = placement.destination.id
    val otherItem = run.bindings.entries.first { it.key != placement.item.role && it.key.kind == placement.item.role.kind }.value
    val otherDestination = run.bindings.entries.first {
        it.key != placement.destination.role && it.key.kind == placement.destination.role.kind
    }.value
    val needs = listOf(Requirement(placement.item.role, Need.GEOMETRY, target))
    private val observed = run.observe("event", run.requirements.roles)
    private val captureNs = run.now - 1

    fun event(trigger: InterventionTrigger, cause: String = "cause", subject: WorldObjectId = target,
        supported: Boolean = true, requirement: List<Requirement> = emptyList(), alternative: WorldObjectId? = null,
        context: TaskContext = run.ctx, clock: String = config.clock, expiry: Long = initialNs + 200,
        issuer: SyntheticInterventionSource = source, producer: String = "fixture-one",
        dependencies: List<EvidenceId> = observed, at: Long = captureNs) =
        issuer.annotate(context, trigger, placement, subject, cause, at, expiry, clock, dependencies, supported,
            requirement, reportedNs = at, producer = producer, alternative = alternative)

    fun ownerEvent(trigger: InterventionTrigger = InterventionTrigger.VERIFICATION_FAILURE,
        quality: InterventionEvidence = InterventionEvidence.UNRESOLVED, missing: Set<MissingReason> = emptySet(),
        need: List<Requirement> = needs, cause: String = "owner") =
        InterventionEvent(run.ctx, trigger, placement, target, cause, captureNs, captureNs, initialNs + 200,
            config.clock, InterventionOrigin.PHYSICAL_VERIFIER, "verifier", observed, need, quality, missing = missing)

    fun newEvidence(captureNs: Long): List<EvidenceId> {
        val prior = run.now
        run.now = captureNs + 1
        return try {
            run.observe("event-$captureNs", run.requirements.roles, captureNs)
        } finally {
            run.now = prior
        }
    }

    fun context(now: Long, movement: InterventionEvent? = null, world: WorldSnapshot = run.world,
        currentTask: TaskDiagnostic = run.state, busy: Boolean = false): InterventionContext {
        val snapshot = world.copy(evaluatedElapsedNs = now, evidenceRecords = PhysicalVerifier.records(world))
        return InterventionContext(currentTask, run.bindings.values.toSet(), snapshot, initialNs + 200, busy, movement)
    }

    fun evaluate(vararg events: InterventionEvent, at: Long = initialNs, movement: InterventionEvent? = null,
        busy: Boolean = false, explicit: Boolean = false) =
        policy.evaluate(events.toList(), context(at, movement, busy = busy), at, explicit)

    fun commit(candidate: InterventionCandidate, at: Long = initialNs) {
        for (phase in listOf(InterventionDelivery.AUTHORIZED, InterventionDelivery.ACCEPTED,
            InterventionDelivery.START_COMMITTED, InterventionDelivery.STARTED, InterventionDelivery.COMPLETED))
            assertTrue(policy.transition(candidate, phase, at))
    }
}

internal class ProSession(allow: Boolean = true, verification: Boolean = true,
    installed: Boolean = true, val authority: Authority = Authority()) {
    var now = 200L
    val source = SyntheticInterventionSource("synthetic-event-annotations")
    val cueSource = SyntheticCueSource("synthetic-physical-annotations")
    private val refs = authority.refs
    val config = proPolicy(authority)
    private val freshness = object : FreshnessPolicy {
        override val reference = refs.freshness
        override fun assess(record: EvidenceRecord, atElapsedNs: Long) = Applicability.CURRENT
    }
    private val goalAuthority = object : SyntheticGoalAuthorization {
        override fun permits(spec: GoalSpec, world: WorldSnapshot) = true
    }
    val boundary = SessionBoundary({ now }, DevelopmentCapturePolicy(), "pro-test",
        SyntheticSessionPolicies(goalAuthority, authority, freshness, ExperimentalSchedulerPolicy(),
            ExperimentalVerificationPolicy(refs.verification, refs.freshness, refs.observationClock, 10000),
            cueSource.takeIf { verification }, SyntheticInterventionSetup(config, proPreferences, source,
                SyntheticInterventionAuthorization(refs.safety, setOf(InterventionModality.ASK,
                    InterventionModality.EARCON, InterventionModality.SPEAK)).takeIf { allow }).takeIf { installed }))
    val token = boundary.start().token!!
    val requirements = GoalCompiler.compile("PACK-A").requirements!!
    val state get() = boundary.taskDiagnostics()!!
    val context get() = state.task!!

    init {
        boundary.permissions(true)
        boundary.foreground(true)
        boundary.enableCamera(true)
        observe("initial")
        activate()
    }

    fun activate() {
        val goal = boundary.submitGoal("PACK-A")!!
        val world = boundary.worldSnapshot()!!
        val bindings = goal.resolution!!.candidates.associate { it.role to it.objectId }
        assertEquals(GoalStatus.VALIDATED, boundary.validateGoal(goal.ref, world.revision,
            requirements.policies.toSet(), bindings)!!.status)
        assertEquals(GoalStatus.ACTIVATED, boundary.activateGoal(goal.ref)!!.status)
    }

    fun observe(name: String): List<EvidenceId> {
        val capture = EvidenceCapture(token, name, now - 2, refs.observationClock, now - 1, null)
        val template = EvidenceFixtures.detections(capture, 10000)
        val detector = template.copy(detections = requirements.roles.mapIndexed { i, _ ->
            template.detections.single().copy(tensorRow = i) })
        val keys = detector.detections.map(TrackingInputs::candidateId)
        val tracks = keys.mapIndexed { i, key ->
            TrackCandidateState(TrackId(token, i + 1L, "fixture-track"), TrackLifecycle.CONFIRMED,
                TrackVisibility.VISIBLE, EvidenceFixtures.box, null, capture.captureNs,
                listOf(ObservationLink(name, key)), setOf(TrackUncertainty.IDENTITY_UNVERIFIED))
        }
        val tracking = EvidenceNormalizer.tracking(capture, detector,
            TrackingResult.Candidates(detector.observation, tracks, emptyList(), "fixture-track"), null) as NormalizedEvidence.Batch
        val request = OcrRequest("ocr-$name", OcrObservation(name, token, capture.captureNs, refs.observationClock,
            capture.receivedElapsedNs), 80, 80, PixelRegion(0, 0, 80, 80), 0, 10000, true,
            keys.map { OcrObjectRegion(it, name, EvidenceFixtures.box) })
        val text = requirements.roles.mapIndexed { i, role ->
            OcrTextCandidate(role.label, null, null, listOf(keys[i]), emptySet())
        }
        val ocr = EvidenceNormalizer.ocr(capture, OcrResult.Candidates(request, now, text, emptySet()), null)
            as NormalizedEvidence.Batch
        val detection = EvidenceFixtures.normalize(capture, detector).map { it.copy(observationQuality = null) }
        val result = boundary.admitEvidence(token, NormalizedEvidence.Batch(capture, detection + tracking.records + ocr.records)) { true }
        assertNull(result.rejection)
        return ocr.records.map { it.id }
    }

    fun event(trigger: InterventionTrigger = InterventionTrigger.INSUFFICIENT_EVIDENCE, cause: String = "new",
        supported: Boolean = false): InterventionEvent {
        val placement = state.step!!.postcondition
        val latest = boundary.worldSnapshot()!!
        val ids = if (supported) latest.objects.getValue(placement.item.id).evidence.filter {
            it.observationId == "initial"
        } else emptyList()
        return source.annotate(context, trigger, placement, placement.item.id, cause, 198, now + 40,
            config.clock, ids, supported, if (supported) emptyList() else
                listOf(Requirement(placement.item.role, Need.GEOMETRY, placement.item.id)))
    }

    fun candidate(event: InterventionEvent = event()) =
        boundary.evaluateInterventionEvents(listOf(event))!!.candidate!!

    fun send(event: TaskEvent) = assertTrue(event.toString(), boundary.taskEvent(context, event))

    fun queuedInstruction(): DeliveryIdentity {
        send(TaskEvent.Evaluate)
        send(TaskEvent.Prepare)
        send(TaskEvent.Authorization(state.candidate!!, true, 1))
        return DeliveryIdentity(context, 1).also { send(TaskEvent.Delivery(it, DeliveryPhase.ACCEPTED, now)) }
    }

    fun verification(): Pair<VerificationRequest, List<EvidenceId>> {
        val ticket = queuedInstruction()
        for (phase in listOf(DeliveryPhase.START_COMMITTED, DeliveryPhase.STARTED, DeliveryPhase.COMPLETED))
            send(TaskEvent.Delivery(ticket, phase, now))
        val request = state.verification!!
        now += 10
        val first = observe("first")
        now += 10
        val second = observe("second")
        send(TaskEvent.LaunchVerification(request, first + second))
        return request to first + second
    }

    fun cues(request: VerificationRequest, ids: List<EvidenceId>, contradicted: Boolean = false): List<PhysicalCue> {
        val records = PhysicalVerifier.records(boundary.worldSnapshot()!!)
        return ids.groupBy { records.getValue(it).evidence.capture }.flatMap { (capture, support) ->
            val kinds = if (contradicted && capture.observationId == "second")
                PhysicalVerifier.physical - CueKind.WITHIN_BOUNDARY - CueKind.EXCLUDES_EXTERIOR + CueKind.EXTERIOR
            else PhysicalVerifier.physical
            kinds.map { kind -> cueSource.annotate(kind, request.step.postcondition, capture,
                support.map { CueDependency(it, DependencyRole.CURRENT) }, 10000, "first", CueKind.BELOW_RIM) }
        }
    }
}

class InterventionPolicyTest {
    @Test fun supportedMovementAndDistractorHaveDifferentRelevance() {
        val f = ProReplay()
        val moved = f.event(InterventionTrigger.TARGET_MOVEMENT)
        assertEquals(InterventionReason.IRRELEVANT, f.evaluate(moved).reason)
        val unrelated = f.event(InterventionTrigger.TARGET_MOVEMENT, subject = f.otherItem)
        assertEquals(InterventionReason.IRRELEVANT, f.evaluate(unrelated, movement = unrelated).reason)
        assertEquals(InterventionModality.SPEAK, f.evaluate(moved, movement = moved).modality)
    }

    @Test fun supportedWrongSelectionAndWrongDestinationRequirePositiveAlternativeBinding() {
        val selection = ProReplay()
        assertEquals(InterventionModality.SPEAK, selection.evaluate(selection.event(InterventionTrigger.WRONG_SELECTION,
            alternative = selection.otherItem)).modality)
        val destination = ProReplay()
        assertEquals(InterventionModality.SPEAK, destination.evaluate(destination.event(InterventionTrigger.WRONG_DESTINATION,
            alternative = destination.otherDestination)).modality)
        val forged = ProReplay()
        assertEquals(InterventionReason.UNSUPPORTED_EVIDENCE,
            forged.evaluate(forged.event(InterventionTrigger.WRONG_DESTINATION, alternative = forged.destination)).reason)
    }

    @Test fun ambiguousSelectionOcclusionAndMissingEvidenceYieldQuestions() {
        for (trigger in listOf(InterventionTrigger.WRONG_SELECTION, InterventionTrigger.OCCLUSION,
            InterventionTrigger.INSUFFICIENT_EVIDENCE)) {
            val f = ProReplay()
            val decision = f.evaluate(f.event(trigger, supported = trigger == InterventionTrigger.OCCLUSION,
                requirement = f.needs))
            assertEquals(InterventionModality.ASK, decision.modality)
            assertEquals(f.needs, decision.candidate!!.requirements)
        }
    }

    @Test fun unsupportedPhysicalAssertionIsNeverSpoken() {
        val f = ProReplay()
        val absent = f.event(InterventionTrigger.TASK_DEVIATION, dependencies = emptyList())
        assertEquals(InterventionModality.ABSTAIN, f.evaluate(absent).modality)
        val stale = f.event(InterventionTrigger.TASK_DEVIATION, at = 50)
        assertEquals(InterventionReason.UNSUPPORTED_EVIDENCE, f.evaluate(stale).reason)
        val fakeIssuer = f.event(InterventionTrigger.TASK_DEVIATION, issuer = SyntheticInterventionSource("fake"))
        assertEquals(InterventionReason.INELIGIBLE_CONTEXT, f.evaluate(fakeIssuer).reason)
    }

    @Test fun semanticEpisodesCooldownAndNewObservations() {
        val f = ProReplay()
        val event = f.event(InterventionTrigger.TASK_DEVIATION)
        val candidate = f.evaluate(event).candidate!!
        f.commit(candidate)
        assertEquals(InterventionReason.DUPLICATE, f.evaluate(event).reason)
        val secondProducer = f.event(InterventionTrigger.TASK_DEVIATION, producer = "another-source")
        assertEquals(InterventionReason.DUPLICATE, f.evaluate(secondProducer, at = f.initialNs + 20).reason)
        val other = ProReplay()
        other.commit(other.evaluate(other.event(InterventionTrigger.TASK_DEVIATION)).candidate!!)
        val distinct = other.event(InterventionTrigger.TASK_DEVIATION, cause = "independent-cause")
        assertEquals(InterventionReason.COOLDOWN, other.evaluate(distinct, at = f.initialNs + 9).reason)
        assertEquals(InterventionModality.SPEAK, other.evaluate(distinct, at = f.initialNs + 10).modality)
    }

    @Test fun olderDistinctEpisodeCannotSupersedeNewerSceneAndPredicatesStayDistinct() {
        val f = ProReplay()
        val current = f.event(InterventionTrigger.TASK_DEVIATION, at = 208, dependencies = f.newEvidence(208))
        f.commit(f.evaluate(current, at = 210).candidate!!, at = 210)
        val late = f.event(InterventionTrigger.TASK_DEVIATION, cause = "earlier-but-different")
        assertEquals(InterventionReason.SUPERSEDED, f.evaluate(late, at = 221).reason)
        val g = ProReplay()
        val geometry = g.event(InterventionTrigger.INSUFFICIENT_EVIDENCE, supported = false, requirement = g.needs)
        val text = g.event(InterventionTrigger.INSUFFICIENT_EVIDENCE, supported = false,
            requirement = g.needs.map { it.copy(need = Need.TEXT) })
        g.commit(g.evaluate(geometry).candidate!!)
        assertEquals(InterventionModality.ASK, g.evaluate(text).modality)
    }

    @Test fun foreignRevisionsAndWrongClockRejected() {
        val f = ProReplay()
        val good = f.event(InterventionTrigger.TASK_DEVIATION)
        val foreign = f.event(good.trigger, context = good.context.copy(token = good.context.token.copy(session = 88)))
        val revision = f.event(good.trigger, context = good.context.copy(task = good.context.task.copy(revision = 88)))
        assertEquals(InterventionReason.INELIGIBLE_CONTEXT, f.evaluate(foreign).reason)
        assertEquals(InterventionReason.INELIGIBLE_CONTEXT, f.evaluate(revision).reason)
        assertEquals(InterventionReason.INVALID_TIME, f.evaluate(f.event(good.trigger, clock = "unrelated")).reason)
        assertEquals(InterventionReason.INVALID_TIME, f.evaluate(f.event(good.trigger, expiry = f.initialNs)).reason)
        assertEquals(InterventionReason.INVALID_TIME, f.evaluate(good, at = f.initialNs - 1).reason)
    }

    @Test fun preferencesApplyBeforeExplicitViewAndArbitrationIsStable() {
        val minimal = InterventionPreferences(InterventionFrequency.MINIMAL, proPreferences.modalities, false)
        val f = ProReplay(preferences = minimal)
        val optional = f.event(InterventionTrigger.INSUFFICIENT_EVIDENCE, supported = false, requirement = f.needs)
        assertEquals(InterventionReason.PREFERENCE, f.evaluate(optional).reason)
        assertEquals(InterventionReason.PREFERENCE, f.evaluate(optional, explicit = true).reason)
        val questions = ProReplay(preferences = InterventionPreferences(InterventionFrequency.MINIMAL,
            proPreferences.modalities, true))
        val requested = questions.event(InterventionTrigger.INSUFFICIENT_EVIDENCE, supported = false, requirement = questions.needs)
        assertEquals(InterventionReason.PREFERENCE, questions.evaluate(requested).reason)
        assertEquals(InterventionModality.ASK, questions.evaluate(requested, explicit = true).modality)
        for (reversed in listOf(false, true)) {
            val g = ProReplay()
            val events = listOf(g.event(InterventionTrigger.INSUFFICIENT_EVIDENCE, supported = false),
                g.event(InterventionTrigger.WRONG_SELECTION, alternative = g.otherItem))
            assertEquals(InterventionReason.BUSY, g.evaluate(*events.toTypedArray(), busy = true).reason)
            val batch = if (reversed) events.reversed() else events
            assertEquals(InterventionTrigger.WRONG_SELECTION, g.evaluate(*batch.toTypedArray()).trigger)
        }
    }

    @Test fun unknownVerificationUnavailableProducerAndInvalidatedCertificateStayDistinct() {
        val unknown = ProReplay()
        assertEquals(InterventionModality.ASK, unknown.evaluate(unknown.ownerEvent()).modality)
        val noProducer = ProReplay()
        val unavailable = noProducer.evaluate(noProducer.ownerEvent(missing = setOf(MissingReason.UNAVAILABLE_PRODUCER)))
        assertEquals(InterventionReason.UNAVAILABLE_PRODUCER, unavailable.reason)
        assertNull(unavailable.candidate)
        val invalidated = ProReplay()
        assertEquals(InterventionModality.ASK, invalidated.evaluate(
            invalidated.ownerEvent(quality = InterventionEvidence.INVALIDATED_CERTIFICATE)).modality)
    }

    @Test fun candidateBudgetAndMemoryFailClosed() {
        val f = ProReplay(maxCauses = 1)
        f.commit(f.evaluate(f.event(InterventionTrigger.TASK_DEVIATION)).candidate!!)
        assertEquals(InterventionReason.CAPACITY,
            f.evaluate(f.event(InterventionTrigger.TASK_DEVIATION, cause = "second"), at = f.initialNs + 10).reason)
        val limited = ProReplay(maxCandidates = 1)
        limited.commit(limited.evaluate(limited.ownerEvent()).candidate!!)
        assertEquals(InterventionReason.BUDGET, limited.evaluate(limited.ownerEvent(cause = "later"),
            at = limited.initialNs + 10).reason)
        assertEquals(InterventionReason.CAPACITY,
            f.evaluate(*List(9) { f.ownerEvent() }.toTypedArray(), at = f.initialNs + 10).reason)
    }

    @Test fun urgentEvidencePreemptsQueuedOptionalFeedbackAndKeepsAReservedSlot() {
        val f = ProSession()
        val low = f.candidate()
        val lowTicket = f.boundary.acceptIntervention(f.boundary.authorizeIntervention(low)!!)!!
        val strong = f.event(InterventionTrigger.TASK_DEVIATION, cause = "urgent", supported = true)
        val urgent = f.boundary.evaluateInterventionEvents(listOf(strong))!!
        assertEquals(InterventionModality.SPEAK, urgent.modality)
        assertEquals(InterventionCancellation.PREEMPTED, urgent.cancellation)
        assertFalse(f.boundary.startIntervention(lowTicket))
        assertNotNull(f.boundary.authorizeIntervention(urgent.candidate!!))

        val g = ProReplay(maxCandidates = 2)
        val optional = g.evaluate(g.ownerEvent()).candidate!!
        assertTrue(g.policy.transition(optional, InterventionDelivery.DENIED, g.initialNs))
        assertEquals(InterventionReason.BUDGET, g.evaluate(g.ownerEvent(cause = "extra")).reason)
        assertEquals(InterventionModality.SPEAK, g.evaluate(g.event(InterventionTrigger.TASK_DEVIATION)).modality)
    }

    @Test fun recursiveDependencyFailureAndUnrelatedRevisionChanges() {
        val f = ProReplay()
        val allEvidence = f.event(InterventionTrigger.TASK_DEVIATION).evidence
        val root = allEvidence.first()
        val dependency = allEvidence.last()
        val event = f.event(InterventionTrigger.TASK_DEVIATION, dependencies = listOf(root))
        val source = f.context(f.initialNs).world
        val original = source.copy(assessments = source.assessments + (root to
            source.assessments.getValue(root).copy(supports = listOf(dependency))))
        val decision = f.policy.evaluate(listOf(event), f.context(f.initialNs, world = original), f.initialNs)
        assertNotNull(decision.candidate)
        val updated = original.copy(revision = original.revision + 1)
        f.policy.reconcile(f.context(f.initialNs, world = updated), f.initialNs)
        assertSame(decision.candidate, f.policy.pendingCandidate())
        val altered = original.copy(assessments = original.assessments + (dependency to
            original.assessments.getValue(dependency).copy(applicability = Applicability.INVALIDATED)))
        f.policy.reconcile(f.context(f.initialNs, world = altered), f.initialNs)
        assertNull(f.policy.pendingCandidate())
        assertEquals(InterventionCancellation.DEPENDENCY, f.policy.diagnostic()!!.cancellation)
    }

    @Test fun gateDenialAndMissingPolicyLeaveNoDispatchRoute() {
        val denied = ProSession(allow = false)
        val event = denied.event()
        assertNull(denied.boundary.authorizeIntervention(denied.candidate(event)))
        assertEquals(InterventionDelivery.DENIED, denied.boundary.interventionDiagnostics()!!.delivery)
        assertEquals(InterventionReason.DUPLICATE, denied.boundary.evaluateInterventionEvents(listOf(event))!!.reason)
        val off = ProSession(installed = false)
        assertNull(off.boundary.evaluateInterventionEvents(listOf(off.event())))
        assertNull(off.boundary.interventionDiagnostics())
    }

    @Test fun dispatchCannotBypassGateAndDeliveryDoesNotCreateVerification() {
        val f = ProSession()
        val before = f.state.state
        val candidate = f.candidate()
        assertNull(f.boundary.acceptIntervention(AuthorizedIntervention(candidate)))
        val authorization = f.boundary.authorizeIntervention(candidate)!!
        assertNull(f.boundary.authorizeIntervention(candidate))
        val ticket = f.boundary.acceptIntervention(authorization)!!
        assertNull(f.boundary.acceptIntervention(authorization))
        assertFalse(f.boundary.startIntervention(InterventionDispatchTicket(authorization)))
        assertFalse(f.boundary.acknowledgeIntervention(ticket, InterventionDelivery.COMPLETED, f.now))
        assertTrue(f.boundary.startIntervention(ticket))
        assertFalse(f.boundary.acknowledgeIntervention(ticket, InterventionDelivery.STARTED, f.now - 1))
        assertTrue(f.boundary.acknowledgeIntervention(ticket, InterventionDelivery.STARTED, f.now))
        assertFalse(f.boundary.acknowledgeIntervention(ticket, InterventionDelivery.STARTED, f.now))
        assertTrue(f.boundary.acknowledgeIntervention(ticket, InterventionDelivery.COMPLETED, f.now))
        assertFalse(f.boundary.acknowledgeIntervention(ticket, InterventionDelivery.COMPLETED, f.now))
        assertEquals(before, f.state.state)
        assertNull(f.state.verification)
    }

    @Test fun serializedMovementFencesPossiblePhysicalInstructionWithoutReplay() {
        val f = ProSession()
        val instruction = f.queuedInstruction()
        f.send(TaskEvent.Delivery(instruction, DeliveryPhase.START_COMMITTED, f.now))
        val event = f.event(InterventionTrigger.TARGET_MOVEMENT, supported = true)
        assertEquals(InterventionModality.SPEAK, f.boundary.evaluateInterventionEvents(listOf(event))!!.modality)
        assertEquals(TaskState.UNKNOWN, f.state.state)
        assertEquals(DeliveryPhase.UNKNOWN, f.state.delivery)
        assertFalse(f.boundary.taskEvent(f.context, TaskEvent.Delivery(instruction, DeliveryPhase.COMPLETED, f.now)))
        assertNull(f.state.verification)
    }

    @Test fun verifierContractMakesContradictionSpeakAndUnknownAsk() {
        val contradiction = ProSession()
        val (request, ids) = contradiction.verification()
        assertTrue(contradiction.boundary.evaluateVerification(request, contradiction.cues(request, ids, contradicted = true)))
        assertEquals(VerificationOutcome.CONTRADICTED, contradiction.boundary.verificationDiagnostics()!!.outcome)
        val d = contradiction.boundary.interventionDiagnostics()!!
        assertEquals(InterventionModality.SPEAK, d.modality)
        assertEquals(InterventionEvidence.SUPPORTED_PHYSICAL, d.evidenceQuality)
        assertEquals(TaskState.UNKNOWN, contradiction.state.state)
        val unknown = ProSession()
        val (uncertain, _) = unknown.verification()
        assertTrue(unknown.boundary.evaluateVerification(uncertain, emptyList()))
        assertEquals(InterventionModality.ASK, unknown.boundary.interventionDiagnostics()!!.modality)
    }

    @Test fun unavailableVerifierExposesAbstention() {
        val f = ProSession(verification = false)
        val (request, _) = f.verification()
        assertTrue(f.boundary.evaluateVerification(request, emptyList()))
        assertEquals(InterventionReason.UNAVAILABLE_PRODUCER, f.boundary.interventionDiagnostics()!!.reason)
        assertNull(f.boundary.interventionDiagnostics()!!.candidate)
    }

    @Test fun certificateInvalidationAfterAdvancementIsConsumedThroughTaskOwner() {
        val f = ProSession()
        val (request, ids) = f.verification()
        assertTrue(f.boundary.evaluateVerification(request, f.cues(request, ids)))
        assertEquals(TaskState.STEP_COMPLETE, f.state.state)
        val old = f.event()
        f.send(TaskEvent.Advance)
        assertEquals(InterventionReason.INELIGIBLE_CONTEXT, f.boundary.evaluateInterventionEvents(listOf(old))!!.reason)
        f.boundary.invalidateWorldGeometry(InvalidationReason.CAMERA_MOVED)
        assertEquals(0, f.state.verifiedSteps)
        assertEquals(InterventionEvidence.INVALIDATED_CERTIFICATE, f.boundary.interventionDiagnostics()!!.evidenceQuality)
    }

    @Test fun goalReplacementPreferencesAndLifecycleFencePendingDispatch() {
        val f = ProSession()
        val old = f.event()
        val candidate = f.candidate(old)
        val authorization = f.boundary.authorizeIntervention(candidate)!!
        f.activate()
        assertNull(f.boundary.acceptIntervention(authorization))
        assertEquals(InterventionReason.INELIGIBLE_CONTEXT, f.boundary.evaluateInterventionEvents(listOf(old))!!.reason)
        val current = f.candidate(f.event(cause = "new-goal"))
        val ticket = f.boundary.acceptIntervention(f.boundary.authorizeIntervention(current)!!)!!
        assertTrue(f.boundary.startIntervention(ticket))
        f.boundary.pause()
        assertEquals(InterventionDelivery.UNKNOWN, f.boundary.interventionDiagnostics()!!.delivery)
        assertFalse(f.boundary.acknowledgeIntervention(ticket, InterventionDelivery.STARTED, f.now))
        f.boundary.resume()
        assertNull(f.boundary.clarifyIntervention())
        assertNull(f.boundary.evaluateInterventionEvents(listOf(old)))
    }

    @Test fun startedDeliveryRevocationStopAndDeletionDoNotReviveWork() {
        val f = ProSession()
        val ticket = f.boundary.acceptIntervention(f.boundary.authorizeIntervention(f.candidate())!!)!!
        assertTrue(f.boundary.startIntervention(ticket))
        assertTrue(f.boundary.acknowledgeIntervention(ticket, InterventionDelivery.STARTED, f.now))
        f.boundary.revokeCameraConsent()
        assertEquals(InterventionDelivery.INTERRUPTED, f.boundary.interventionDiagnostics()!!.delivery)
        assertFalse(f.boundary.acknowledgeIntervention(ticket, InterventionDelivery.COMPLETED, f.now))
        f.boundary.stop()
        f.boundary.deleteSession()
        assertNull(f.boundary.interventionDiagnostics())
        assertFalse(f.boundary.acknowledgeIntervention(ticket, InterventionDelivery.UNKNOWN, f.now))
    }

    @Test fun viewRefusalCancelsPendingQuestionAndRejectsAdditionalObservation() {
        val f = ProSession()
        val pending = f.candidate()
        f.boundary.setInterventionPreferences(InterventionPreferences(InterventionFrequency.STANDARD,
            proPreferences.modalities, false))
        assertEquals(InterventionCancellation.PREFERENCE, f.boundary.interventionDiagnostics()!!.cancellation)
        assertNull(f.boundary.authorizeIntervention(pending))
        val ticket = f.queuedInstruction()
        for (phase in listOf(DeliveryPhase.START_COMMITTED, DeliveryPhase.STARTED, DeliveryPhase.COMPLETED))
            f.send(TaskEvent.Delivery(ticket, phase, f.now))
        assertFalse(f.boundary.taskEvent(f.context, TaskEvent.RequestObservation))
    }

    @Test fun exhaustedRecoveryIsSilentAtDispatchAndCannotReplenishWithGoalEdit() {
        val limits = TaskLimits(12, 2, 24, 12, 0, 3, 3, 10000, 120)
        val f = ProSession(authority = Authority(limits))
        val (request, _) = f.verification()
        assertTrue(f.boundary.evaluateVerification(request, emptyList()))
        f.now += 10
        val evidence = f.observe("recovery")
        f.send(TaskEvent.Recover(evidence))
        assertEquals(TaskFailure.RETRY_EXHAUSTED, f.state.failure)
        assertEquals(InterventionReason.BUDGET, f.boundary.interventionDiagnostics()!!.reason)
        assertNull(f.boundary.interventionDiagnostics()!!.candidate)
        f.activate()
        assertEquals(0, f.state.remaining[AttemptKind.RECOVERY])
    }

    @Test fun permissionLossCancelsBeforeStartAndExpiryRejectsLateDelivery() {
        val f = ProSession()
        val auth = f.boundary.authorizeIntervention(f.candidate())!!
        val ticket = f.boundary.acceptIntervention(auth)!!
        f.boundary.permissions(false)
        assertFalse(f.boundary.startIntervention(ticket))
        assertEquals(InterventionDelivery.CANCELLED_BEFORE_START, f.boundary.interventionDiagnostics()!!.delivery)
        val g = ProSession()
        val old = g.boundary.acceptIntervention(g.boundary.authorizeIntervention(g.candidate())!!)!!
        assertTrue(g.boundary.startIntervention(old))
        g.now += 40
        assertFalse(g.boundary.acknowledgeIntervention(old, InterventionDelivery.STARTED, g.now - 39))
        assertEquals(InterventionCancellation.EXPIRED, g.boundary.interventionDiagnostics()!!.cancellation)
    }

    @Test fun concurrentStopOrDeletionAndAcknowledgmentNeverReviveAnything() {
        val threads = Executors.newFixedThreadPool(2)
        try {
            repeat(12) { iteration ->
                val f = ProSession()
                val ticket = f.boundary.acceptIntervention(f.boundary.authorizeIntervention(f.candidate())!!)!!
                assertTrue(f.boundary.startIntervention(ticket))
                assertTrue(f.boundary.acknowledgeIntervention(ticket, InterventionDelivery.STARTED, f.now))
                val ready = CountDownLatch(1)
                val acknowledge = threads.submit<Boolean> {
                    ready.await()
                    f.boundary.acknowledgeIntervention(ticket, InterventionDelivery.COMPLETED, f.now)
                }
                val stop = threads.submit {
                    ready.await()
                    if (iteration % 2 == 0) f.boundary.stop() else f.boundary.deleteSession()
                }
                ready.countDown()
                acknowledge.get(5, TimeUnit.SECONDS)
                stop.get(5, TimeUnit.SECONDS)
                assertNull(f.boundary.interventionDiagnostics())
                assertNull(f.boundary.taskDiagnostics()?.verification)
                assertFalse(f.boundary.acknowledgeIntervention(ticket, InterventionDelivery.COMPLETED, f.now))
            }
        } finally {
            threads.shutdownNow()
        }
    }
}
