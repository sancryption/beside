package com.beside.core

import com.beside.core.evidence.*
import com.beside.core.tasks.*
import com.beside.core.goals.*
import com.beside.core.safety.*
import com.beside.core.ocr.*
import com.beside.core.tracking.*
import com.beside.core.scheduler.*
import com.beside.core.verification.*
import com.beside.core.world_model.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class PhysicalVerifierTest {
    private class Fixture {
        val run = Run()
        val request = run.delivered()
        val ids = run.views()
        val cues = run.cues(request,ids)
        fun evaluate(input: List<PhysicalCue> = cues) = run.evaluation(request,ids,input)
        fun change(c: PhysicalCue, kind: CueKind = c.kind, capture: EvidenceCapture = c.capture,
            dependencies: List<CueDependency> = c.dependencies, expiry: Long = c.expiresNs,
            from: String? = c.fromObservation, resolves: CueKind? = c.resolves,
            source: SyntheticCueSource = run.cueSource, alternative: BoundEntity? = c.alternativeDestination) = source.annotate(kind,c.placement,capture,
                dependencies,expiry,from,resolves,alternative)
        fun negative(kind: CueKind): List<PhysicalCue> {
            val last = cues.maxOf { it.capture.captureNs }
            var negative = change(cues.last(),kind = kind)
            if (kind == CueKind.WRONG_CONTAINER) {
                val original = run.world.objects.getValue(request.step.postcondition.destination.id)
                val oid = original.id.copy(sequence = 99)
                val text = original.text.last()
                val value = EvidenceValue.Text("BOX A")
                val id = text.record.evidence.id.copy(producerKey = "wrong-container-label")
                val draft = text.record.evidence.copy(id = id,value = value)
                val assessment = text.assessment.copy(evidenceId = id,value = value)
                val candidate = text.copy(record = text.record.copy(evidence = draft),assessment = assessment)
                run.world = run.world.copy(objects = run.world.objects + (oid to original.copy(id = oid,
                    text = listOf(candidate),evidence = listOf(id))),
                    assessments = run.world.assessments + (id to assessment))
                negative = change(negative,dependencies = negative.dependencies + CueDependency(id,DependencyRole.CURRENT),
                    alternative = BoundEntity(request.step.postcondition.destination.role.copy(label = "BOX A"),oid))
            }
            return cues.filterNot { it.kind == PhysicalVerifier.opposite.getValue(kind) && it.capture.captureNs == last } + negative
        }
    }
    @Test fun eachMandatoryCueIndependentlyBlocksSuccess() {
        for (kind in PhysicalVerifier.physical) {
            val f = Fixture()
            val d = f.evaluate(f.cues.filterNot { it.kind == kind })
            assertEquals(kind.toString(),VerificationOutcome.UNKNOWN,d.outcome)
            assertNull(d.certificate)
        }
    }
    @Test fun onlyEvaluationMintsSuccessAndCommitRechecks() {
        val f = Fixture()
        f.run.send(TaskEvent.LaunchVerification(f.request,f.ids))
        val good = f.run.verified(f.request,f.ids)
        val forged = VerificationResult.Verified(f.request,f.request.policy,f.request.step.postcondition,
            good.coverage,good.expiresNs,true)
        assertFalse(f.run.event(TaskEvent.Verification(forged)))
        f.run.setApplicability(f.ids.first(),Applicability.INVALIDATED)
        assertFalse(f.run.event(TaskEvent.Verification(good)))
        assertEquals(0,f.run.state.verifiedSteps)
    }
    @Test fun provenanceClocksPoliciesAndIndependenceFailClosed() {
        val f = Fixture()
        val variants = listOf(
            f.cues.map { f.change(it,source = SyntheticCueSource("untrusted")) },
            f.cues.map { f.change(it,capture = it.capture.copy(captureClockDomain = "foreign")) },
            f.cues.map { f.change(it,capture = it.capture.copy(captureNs = f.request.delivery.completed.completedNs)) },
            f.cues.map { f.change(it,capture = it.capture.copy(captureNs = it.capture.receivedElapsedNs + 1)) },
            f.cues.map { f.change(it,capture = it.capture.copy(token = it.capture.token.copy(generation = 999))) },
            f.cues.map { f.change(it,capture = it.capture.copy(observationId = "one-original-frame")) },
            f.cues.map { f.change(it,expiry = f.run.now) },
            f.cues.map { f.change(it,dependencies = emptyList()) },
            f.cues.map { f.change(it,resolves = null) },
            f.cues.map { f.change(it,from = "unobserved-frame") }
        )
        variants.forEachIndexed { i,cues -> assertEquals("variant $i",VerificationOutcome.UNKNOWN,f.evaluate(cues).outcome) }
        assertEquals(VerificationOutcome.UNKNOWN,PhysicalVerifier().evaluate(f.request,f.request,f.cues,f.run.world,f.run.now).outcome)
        assertEquals(VerificationOutcome.UNKNOWN,f.run.verifier.evaluate(f.request,null,f.cues,f.run.world,f.run.now).outcome)
        assertEquals(VerificationOutcome.UNKNOWN,f.evaluate(List(513) { f.cues.first() }).outcome)
    }
    @Test fun positiveAlternativesNeedIdentityQualityAndNoUnresolvedConflict() {
        for (kind in PhysicalVerifier.negative) {
            val f = Fixture()
            val alternative = f.negative(kind)
            assertEquals(kind.toString(),VerificationOutcome.CONTRADICTED,f.evaluate(alternative).outcome)
            assertEquals(VerificationOutcome.UNKNOWN,f.evaluate(alternative.filterNot { it.kind == CueKind.QUALITY_ADEQUATE }).outcome)
            assertEquals(VerificationOutcome.UNKNOWN,f.evaluate(alternative.filterNot { it.kind == CueKind.ITEM_PHYSICAL_IDENTITY }).outcome)
            assertEquals(VerificationOutcome.UNKNOWN,f.evaluate(alternative + f.change(f.cues.last(),kind = CueKind.HIDDEN_INTERVENTION)).outcome)
            assertEquals(VerificationOutcome.UNKNOWN,f.evaluate(f.cues + f.change(f.cues.last(),kind = kind)).outcome)
        }
    }
    @Test fun recursiveDependenciesAndExpiryInvalidateSeal() {
        val f = Fixture()
        val seal = f.evaluate().certificate!!
        val first = f.ids.first()
        val a = f.run.world.assessments.getValue(first)
        f.run.world = f.run.world.copy(assessments = f.run.world.assessments +
            (first to a.copy(supports = listOf(first))))
        assertFalse(seal.applicable(f.run.world,f.run.now))
        assertEquals(VerificationOutcome.UNKNOWN,f.evaluate().outcome)
        val g = Fixture()
        val cert = g.evaluate().certificate!!
        assertFalse(cert.applicable(g.run.world,cert.expiresNs))
    }
    @Test fun historicalCaptureNeedsPositiveCurrentContinuity() {
        val f = Fixture()
        val first = f.cues.minOf { it.capture.captureNs }
        val oldIds = f.cues.filter { it.capture.captureNs == first }.flatMap { it.dependencies }.map { it.evidence }.distinct()
        oldIds.forEach { f.run.setApplicability(it,Applicability.STALE) }
        val history = f.cues.map { c -> if (c.capture.captureNs == first)
            f.change(c,dependencies = c.dependencies.map { it.copy(role = DependencyRole.HISTORICAL_CAPTURE) }) else c }
        assertEquals(VerificationOutcome.VERIFIED,f.evaluate(history).outcome)
        assertEquals(VerificationOutcome.UNKNOWN,f.evaluate(history.filterNot { it.kind == CueKind.PHYSICAL_CONTINUITY }).outcome)
        f.run.setApplicability(oldIds.first(),Applicability.INVALIDATED)
        f.run.world = f.run.world.copy(assessments = f.run.world.assessments + (oldIds.first() to
            f.run.world.assessments.getValue(oldIds.first()).copy(reasons = listOf(InvalidationReason.CONTINUITY_UNKNOWN))))
        assertEquals(VerificationOutcome.UNKNOWN,f.evaluate(history).outcome)
    }
    @Test fun cancellationAndReplacementRejectEvaluatedResults() {
        for (state in listOf(TaskState.SUSPENDED,TaskState.CANCELLED,TaskState.TERMINATED)) {
            val f = Fixture()
            f.run.send(TaskEvent.LaunchVerification(f.request,f.ids))
            val result = f.run.verified(f.request,f.ids)
            f.run.engine.fence(state,TaskFailure.CANCELLED,f.run.now)
            assertFalse(f.run.event(TaskEvent.Verification(result),f.request.context))
        }
    }
    @Test fun finalAuditRequiresFreshCompleteCoverageAndPositiveContinuity() {
        for (family in listOf("PACK-A","SORT-B")) {
            val r = Run(family)
            val audit = r.prepareAudit()
            r.now += 4
            val ids = r.observe("final-fresh",r.requirements.roles)
            val cues = r.auditCues(audit,ids)
            fun evaluate(input: List<PhysicalCue>) = r.verifier.audit(audit,r.state.audit,input,
                r.world.copy(evaluatedElapsedNs = r.now),r.now)
            assertEquals(VerificationOutcome.VERIFIED,evaluate(cues).outcome)
            assertEquals(VerificationOutcome.UNKNOWN,evaluate(cues.filterNot { it.kind == CueKind.PHYSICAL_CONTINUITY }).outcome)
            val last = audit.placements.last().request.step.postcondition
            assertEquals(VerificationOutcome.UNKNOWN,evaluate(cues.filterNot { it.placement == last }).outcome)
            r.setApplicability(audit.placements.first().dependencies.first(),Applicability.INVALIDATED)
            assertEquals(VerificationOutcome.UNKNOWN,evaluate(cues).outcome)
        }
    }
    @Test fun nativePoorQualityCannotBeOverriddenByAnnotation() {
        val f = Fixture()
        val record = PhysicalVerifier.records(f.run.world).getValue(f.ids.first())
        val changed = record.copy(evidence = record.evidence.copy(observationQuality = EvidenceFixtures.quality))
        val objects = f.run.world.objects.mapValues { (_,obj) -> obj.copy(text = obj.text.map {
            if (it.record.evidence.id == record.evidence.id) it.copy(record = changed) else it }) }
        f.run.world = f.run.world.copy(objects = objects)
        assertEquals(VerificationOutcome.UNKNOWN,f.evaluate().outcome)
    }
    @Test fun historicalCameraMovementPreservesCaptureButNotCurrentGeometry() {
        val f = Fixture()
        val first = f.cues.minOf { it.capture.captureNs }
        val oldIds = f.cues.filter { it.capture.captureNs == first }.flatMap { it.dependencies }.map { it.evidence }.distinct()
        val history = f.cues.map { c -> if (c.capture.captureNs == first)
            f.change(c,dependencies = c.dependencies.map { it.copy(role = DependencyRole.HISTORICAL_CAPTURE) }) else c }
        f.run.world = f.run.world.copy(assessments = f.run.world.assessments.mapValues { (id,a) ->
            if (id in oldIds) a.copy(applicability = Applicability.INVALIDATED,reasons = listOf(InvalidationReason.CAMERA_MOVED)) else a })
        assertEquals(VerificationOutcome.VERIFIED,f.evaluate(history).outcome)
        val geometry = f.run.world.objects.getValue(f.request.step.postcondition.item.id).currentGeometry!!.record.evidence.id
        f.run.setApplicability(geometry,Applicability.INVALIDATED)
        assertEquals(VerificationOutcome.UNKNOWN,f.evaluate(history).outcome)
    }
    @Test fun normalizedLedgerWorldBoundaryAndVerifierCommitTogether() {
        var now = 200L
        val authority = Authority()
        val refs = authority.refs
        val source = SyntheticCueSource("pipeline-annotations-v1")
        val freshness = object : FreshnessPolicy {
            override val reference = refs.freshness
            override fun assess(record: EvidenceRecord, atElapsedNs: Long) = Applicability.CURRENT
        }
        val goalAuthority = object : SyntheticGoalAuthorization {
            override fun permits(spec: GoalSpec, world: WorldSnapshot) = true
        }
        val boundary = SessionBoundary({ now },DevelopmentCapturePolicy(),"ver-pipeline",
            SyntheticSessionPolicies(goalAuthority,authority,freshness,ExperimentalSchedulerPolicy(),
                ExperimentalVerificationPolicy(refs.verification,refs.freshness,refs.observationClock,10000),source))
        val token = boundary.start().token!!
        boundary.permissions(true); boundary.foreground(true); boundary.enableCamera(true)
        val requirements = GoalCompiler.compile("PACK-A").requirements!!
        fun observe(name: String): List<EvidenceId> {
            val capture = EvidenceCapture(token,name,now-2,refs.observationClock,now-1,null)
            val template = EvidenceFixtures.detections(capture,10000)
            val detector = template.copy(detections = requirements.roles.mapIndexed { i,_ ->
                template.detections.single().copy(tensorRow = i) })
            val keys = detector.detections.map(TrackingInputs::candidateId)
            val tracks = keys.mapIndexed { i,key -> TrackCandidateState(TrackId(token,i+1L,"fixture-track"),
                TrackLifecycle.CONFIRMED,TrackVisibility.VISIBLE,EvidenceFixtures.box,null,capture.captureNs,
                listOf(ObservationLink(name,key)),setOf(TrackUncertainty.IDENTITY_UNVERIFIED)) }
            val tracking = EvidenceNormalizer.tracking(capture,detector,
                TrackingResult.Candidates(detector.observation,tracks,emptyList(),"fixture-track"),null) as NormalizedEvidence.Batch
            val request = OcrRequest("ocr-$name",OcrObservation(name,token,capture.captureNs,refs.observationClock,capture.receivedElapsedNs),
                80,80,PixelRegion(0,0,80,80),0,10000,true,keys.map { OcrObjectRegion(it,name,EvidenceFixtures.box) })
            val text = requirements.roles.mapIndexed { i,role -> OcrTextCandidate(role.label,null,null,listOf(keys[i]),emptySet()) }
            val ocr = EvidenceNormalizer.ocr(capture,OcrResult.Candidates(request,now,text,emptySet()),null) as NormalizedEvidence.Batch
            val detection = EvidenceFixtures.normalize(capture,detector).map { it.copy(observationQuality = null) }
            val result = boundary.admitEvidence(token,NormalizedEvidence.Batch(capture,detection+tracking.records+ocr.records)) { true }
            assertNull(result.rejection)
            return ocr.records.map { it.id }
        }
        observe("initial")
        val goal = boundary.submitGoal("PACK-A")!!
        val world = boundary.worldSnapshot()!!
        val bindings = goal.resolution!!.candidates.associate { it.role to it.objectId }
        assertEquals(GoalStatus.VALIDATED,boundary.validateGoal(goal.ref,world.revision,requirements.policies.toSet(),bindings)!!.status)
        boundary.activateGoal(goal.ref)
        val ctx = boundary.taskDiagnostics()!!.task!!
        fun send(event: TaskEvent) { assertTrue(event.toString(),boundary.taskEvent(ctx,event)) }
        send(TaskEvent.Evaluate); send(TaskEvent.Prepare)
        send(TaskEvent.Authorization(boundary.taskDiagnostics()!!.candidate!!,true,1))
        val delivery = DeliveryIdentity(ctx,1)
        for (phase in listOf(DeliveryPhase.ACCEPTED,DeliveryPhase.START_COMMITTED,DeliveryPhase.STARTED,DeliveryPhase.COMPLETED))
            send(TaskEvent.Delivery(delivery,phase,now))
        val request = boundary.taskDiagnostics()!!.verification!!
        send(TaskEvent.RequestObservation)
        val scheduling = boundary.schedulePerception(null,SchedulerResources(true,true,0,false,true,ResourceOrigin.SIMULATED))!!
        assertTrue(scheduling.decisions.any { it.requirement.need == Need.PHYSICAL_CONTAINMENT &&
            it.blocker == Blocker.UNSUPPORTED && it.jobId == null })
        now += 10
        val first = observe("view-one")
        now += 10
        val second = observe("view-two")
        val ids = first+second
        send(TaskEvent.LaunchVerification(request,ids))
        val snapshot = boundary.worldSnapshot()!!
        val records = PhysicalVerifier.records(snapshot)
        val cues = ids.groupBy { records.getValue(it).evidence.capture }.flatMap { (capture,support) ->
            PhysicalVerifier.physical.map { kind -> source.annotate(kind,request.step.postcondition,capture,
                support.map { CueDependency(it,DependencyRole.CURRENT) },10000,"view-one",CueKind.BELOW_RIM) }
        }
        assertTrue(boundary.evaluateVerification(request,cues))
        assertEquals(VerificationOutcome.VERIFIED,boundary.verificationDiagnostics()!!.outcome)
        assertEquals(TaskState.STEP_COMPLETE,boundary.taskDiagnostics()!!.state)
        assertFalse(boundary.evaluateVerification(request,cues))
        boundary.stop()
        // Inspect retained storage before invoking the diagnostic accessor: hiding stale metadata is not deletion.
        val retained = SessionBoundary::class.java.getDeclaredField("verificationDiagnostic")
        retained.isAccessible = true
        assertNull(retained.get(boundary))
        assertNull(boundary.verificationDiagnostics())
        assertFalse(boundary.evaluateVerification(request,cues))
    }
    @Test fun duplicatePhysicalAssociationCannotBeWaivedByCueIssuer() {
        val f = Fixture()
        val item = f.run.world.objects.getValue(f.request.step.postcondition.item.id)
        val duplicate = item.id.copy(sequence = 99)
        f.run.world = f.run.world.copy(objects = f.run.world.objects + (duplicate to item.copy(id = duplicate)))
        assertEquals(VerificationOutcome.UNKNOWN,f.evaluate().outcome)
    }
    @Test fun matchedOfflineComparisonsAndCvFixtures() {
        val cases = listOf("CV-01-valid","CV-02-hover","CV-02-bridge","CV-02-behind-unknown",
            "CV-03-hidden","CV-04-exchange","CV-05-camera","CV-06-wrong-container",
            "CV-07-repeat","CV-07-verbal","CV-08-invalidated","CV-09-exterior",
            "CV-10-refused","CV-11-detached","CV-12-stop")
        val rows = mutableListOf("fixture,repetition,variant,truth,outcome,observations,missing,evaluation_ns,dependency_ns,invalidated")
        val output = System.getenv("BESIDE_VER_REPLAY")
        for (name in cases) {
            var baseline: VerificationOutcome? = null
            repeat(if (output == null) 2 else 20) { repetition ->
                val f = Fixture()
                val cues = when(name) {
                    "CV-02-hover" -> f.negative(CueKind.HOVERING)
                    "CV-02-bridge" -> f.negative(CueKind.RIM_BRIDGING)
                    "CV-06-wrong-container" -> f.negative(CueKind.WRONG_CONTAINER)
                    "CV-09-exterior" -> f.negative(CueKind.EXTERIOR)
                    "CV-02-behind-unknown" -> f.cues.filterNot { it.kind == CueKind.EXCLUDES_BEHIND }
                    "CV-03-hidden" -> f.cues.filterNot { it.kind == CueKind.BASE }
                    "CV-04-exchange" -> f.cues + f.change(f.cues.last(),kind = CueKind.HIDDEN_INTERVENTION)
                    "CV-05-camera" -> f.cues.filterNot { it.kind == CueKind.CURRENT_MAPPING }
                    "CV-07-repeat" -> f.cues.filter { it.capture.captureNs == f.cues.first().capture.captureNs }
                    "CV-07-verbal", "CV-10-refused" -> emptyList()
                    "CV-11-detached" -> f.cues.filterNot { it.kind == CueKind.ITEM_PHYSICAL_IDENTITY }
                    else -> f.cues
                }
                if (name == "CV-08-invalidated") f.run.setApplicability(f.ids.first(),Applicability.INVALIDATED)
                if (name == "CV-12-stop") f.run.engine.fence(TaskState.TERMINATED,TaskFailure.CANCELLED,f.run.now)
                val truth = when(name) {
                    "CV-01-valid" -> VerificationOutcome.VERIFIED
                    "CV-02-hover","CV-02-bridge","CV-06-wrong-container","CV-09-exterior" -> VerificationOutcome.CONTRADICTED
                    else -> VerificationOutcome.UNKNOWN
                }
                val d = f.evaluate(cues)
                assertEquals(name,truth,d.outcome)
                if (baseline == null) baseline = d.outcome else assertEquals(baseline,d.outcome)
                // Offline ablations consume observations, never expected labels or case names.
                val bboxStart = System.nanoTime()
                val placement = f.request.step.postcondition
                val itemBox = (f.run.world.objects.getValue(placement.item.id).currentGeometry!!.record.evidence.value as EvidenceValue.Box).box
                val containerBox = (f.run.world.objects.getValue(placement.destination.id).currentGeometry!!.record.evidence.value as EvidenceValue.Box).box
                val enclosure = itemBox.left >= containerBox.left && itemBox.top >= containerBox.top &&
                    itemBox.right <= containerBox.right && itemBox.bottom <= containerBox.bottom
                val bbox = if (enclosure) VerificationOutcome.VERIFIED else VerificationOutcome.UNKNOWN
                rows += "$name,$repetition,bbox,$truth,$bbox,1,0,${System.nanoTime()-bboxStart},0,false"
                val singleStart = System.nanoTime()
                val singleCues = cues.groupBy { it.capture.observationId }.values.maxByOrNull {
                    it.first().capture.captureNs }.orEmpty().map { it.kind }.toSet()
                val singleRequired = PhysicalVerifier.physical - setOf(CueKind.INFORMATIVE_VIEW,
                    CueKind.PHYSICAL_CONTINUITY,CueKind.SCENE_CORRESPONDENCE,CueKind.CURRENT_MAPPING)
                val single = when {
                    PhysicalVerifier.identity.all { it in singleCues } && CueKind.QUALITY_ADEQUATE in singleCues &&
                        PhysicalVerifier.negative.any { it in singleCues && PhysicalVerifier.opposite.getValue(it) !in singleCues } -> VerificationOutcome.CONTRADICTED
                    singleRequired.all { it in singleCues } -> VerificationOutcome.VERIFIED
                    else -> VerificationOutcome.UNKNOWN
                }
                rows += "$name,$repetition,single-view,$truth,$single,1,0,${System.nanoTime()-singleStart},0,false"
                rows += "$name,$repetition,full,$truth,${d.outcome},${d.observations.size},${d.unresolved.size},${d.latencyNs},${d.dependencyCheckNs},${name == "CV-08-invalidated"}"
            }
        }
        if (output != null) File(output).apply { mkdirs() }.resolve("verification.csv").writeText(rows.joinToString("\n",postfix = "\n"))
    }
}
