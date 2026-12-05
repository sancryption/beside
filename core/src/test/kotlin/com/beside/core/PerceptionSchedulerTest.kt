package com.beside.core

import com.beside.core.evidence.*
import com.beside.core.goals.*
import com.beside.core.ocr.PixelRegion
import com.beside.core.ocr.*
import com.beside.core.spatial.*
import com.beside.core.scheduler.*
import com.beside.core.world_model.*
import com.beside.core.tracking.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

internal class ExperimentalSchedulerPolicy(val limit: Int = 32) : SchedulerPolicy {
    override val reference = "synthetic-scheduler-v1"
    override val budget = BudgetPolicy("synthetic-session-$limit",limit,10000)
    override val maxPending = 16
    override val maxInFlight = 1
    override val starvationNs = 100L
    override val freshnessReference = "synthetic-current-v1"
    override fun terms(operation: Operation, requirement: Requirement) = UtilityTerms(1.0,1.0,1.0,1.0,
        if(operation == Operation.OCR_ROI) .5 else .25,.25,0.0,0.0,0.0)
}

class PerceptionSchedulerTest {
    private val token = EvidenceFixtures.token
    private val role = EntityRole("NOTEBOOK R1",RoleKind.ITEM)
    private val consent = ConsentContext("synthetic",1)
    private val resources = SchedulerResources(true,true,0,false,true,ResourceOrigin.SIMULATED)
    private val policy = ExperimentalSchedulerPolicy()
    private fun world(now: Long = 200, status: Applicability? = null, need: Need = Need.CLASS,
        ambiguous: Boolean = false, captureTime: Long = 100): WorldSnapshot {
        val ledger = EvidenceLedger(EvidenceSession(token))
        val model = SessionWorldModel(EvidenceSession(token),object: FreshnessPolicy {
            override val reference = policy.freshnessReference
            override fun assess(record: EvidenceRecord, atElapsedNs: Long) = status ?: Applicability.CURRENT
        })
        if(status != null) {
            val c=EvidenceFixtures.capture(tick=captureTime)
            val drafts = EvidenceFixtures.normalize(c,EvidenceFixtures.detections(c,pair=true)).mapIndexed { i,e ->
                if(i==0) e.copy(value=EvidenceValue.Text(role.label)) else e }
            assertNull(ledger.admit(token,drafts,{captureTime+2}) {true}.rejection)
        }
        val w = model.refresh(ledger,now,token)
        return if(!ambiguous) w else w.copy(objects=w.objects.mapValues { (_,v) -> v.copy(identity=IdentityStatus.AMBIGUOUS) })
    }
    private fun scope(w: WorldSnapshot, p: ExperimentalSchedulerPolicy = policy): Pair<GoalManager,GoalDiagnostic> {
        val m=GoalManager(token,reviewedBudgets=listOf(p.budget))
        val d=m.receive("PACK-A",w)!!
        return m to m.requestScope(d.ref,consent,p.budget,100)!!
    }
    private fun scheduler(w:WorldSnapshot=world(), p:ExperimentalSchedulerPolicy=policy): PerceptionScheduler {
        val s=PerceptionScheduler(EvidenceSession(token),p)
        assertTrue(s.bind(scope(w,p).second,token,consent,200))
        return s
    }
    private fun frame(id:String="frame", now:Long=200, quality:Boolean=true, roi:Boolean=true,
        deps:List<EvidenceId> = emptyList()) = SchedulerFrame(EvidenceFixtures.capture(id,if(id=="first") 100 else now),quality,now+500,
        if(roi) mapOf(role to PixelRegion(1,1,10,10)) else emptyMap(),deps)
    private fun evaluate(s:PerceptionScheduler,w:WorldSnapshot=world(),r:Requirement=Requirement(role,Need.CLASS),
        f:SchedulerFrame?=frame(),res:SchedulerResources=resources) = s.evaluate(w,f,res,w.evaluatedElapsedNs,listOf(r))
    private fun job(s:PerceptionScheduler,w:WorldSnapshot=world()): PerceptionJob {
        evaluate(s,w); return s.reserve(w.evaluatedElapsedNs,resources)!!
    }

    @Test fun missingEvidenceSelectsDetectionAndRoiText() {
        for((need,op) in listOf(Need.CLASS to Operation.DETECT,Need.GEOMETRY to Operation.DETECT,Need.TEXT to Operation.OCR_ROI)) {
            val d=evaluate(scheduler(),r=Requirement(role,need)).decisions.single()
            assertEquals(op,d.operation); assertNull(d.blocker); assertNotNull(d.jobId)
        }
    }
    @Test fun currentEvidenceSuppressesButAllNoncurrentStatesAcquire() {
        for(state in Applicability.entries) {
            val w=world(status=state); val s=scheduler(w)
            val d=evaluate(s,w).decisions.single()
            assertEquals(state==Applicability.CURRENT,d.blocker==Blocker.SUFFICIENT)
            if(state!=Applicability.CURRENT) assertNotNull(d.jobId)
        }
    }
    @Test fun unknownPolicyNeverMakesEvidenceSufficient() {
        val w=world(status=Applicability.CURRENT).let { it.copy(assessments=it.assessments.mapValues { (_,a)->a.copy(policy="unresolved") }) }
        assertNotEquals(Blocker.SUFFICIENT,evaluate(scheduler(w),w).decisions.single().blocker)
    }
    @Test fun lostTrackHistoricalBoxCannotSuppressLocationReacquisition() {
        val current=world(status=Applicability.CURRENT)
        assertEquals(Blocker.SUFFICIENT,evaluate(scheduler(current),current,Requirement(role,Need.GEOMETRY)).decisions.single().blocker)
        val lost=current.copy(objects=current.objects.mapValues { (_,obj) -> obj.copy(
            currentGeometry=null,lifecycle=TrackLifecycle.LOST,visibility=TrackVisibility.NOT_VISIBLE) })
        val decision=evaluate(scheduler(lost),lost,Requirement(role,Need.GEOMETRY)).decisions.single()
        assertNull(decision.blocker); assertNotNull(decision.jobId)
    }
    @Test fun ambiguousIdentityAndUnsupportedTransformsStayUnresolved() {
        val w=world(status=Applicability.CURRENT,ambiguous=true)
        assertEquals(Deficiency.AMBIGUOUS_IDENTITY,evaluate(scheduler(w),w).decisions.single().deficiency)
        for(n in listOf(Need.TABLE_RELATION,Need.IDENTITY,Need.UNSUPPORTED))
            assertNull(evaluate(scheduler(),r=Requirement(role,n)).decisions.single().jobId)
    }
    @Test fun roiFrameQualityAndObservationDiversityAreHardGates() {
        assertEquals(Blocker.ROI,evaluate(scheduler(),r=Requirement(role,Need.TEXT),f=frame(roi=false)).decisions.single().blocker)
        assertEquals(Blocker.QUALITY,evaluate(scheduler(),f=frame(quality=false)).decisions.single().blocker)
        assertEquals(Blocker.FRAME,evaluate(scheduler(),f=null).decisions.single().blocker)
        assertEquals(Blocker.DIVERSITY,evaluate(scheduler(),r=Requirement(role,Need.CLASS,
            diversity=Diversity(excludedObservation="frame"))).decisions.single().blocker)
        assertEquals(Blocker.DIVERSITY,evaluate(scheduler(),r=Requirement(role,Need.CLASS,
            diversity=Diversity(afterElapsedNs=200))).decisions.single().blocker)
    }
    @Test fun repeatedFrameIsNotIndependentEvidence() {
        val w=world(status=Applicability.CURRENT)
        assertNotEquals(Blocker.SUFFICIENT,evaluate(scheduler(w),w,Requirement(role,Need.CLASS,
            diversity=Diversity(excludedObservation="first"))).decisions.single().blocker)
    }
    @Test fun trackingRequiresCurrentSameObservationDetectorDependencies() {
        val s=scheduler()
        assertEquals(Blocker.DEPENDENCY,evaluate(s,r=Requirement(role,Need.CONTINUITY)).decisions.single().blocker)
        val w=world(status=Applicability.CURRENT)
        val d=evaluate(scheduler(w),w,Requirement(role,Need.CONTINUITY),frame("first",deps=w.assessments.keys.toList())).decisions.single()
        assertNull(d.blocker)
        assertEquals(Blocker.DEPENDENCY,evaluate(scheduler(w),w,Requirement(role,Need.CONTINUITY),
            frame("other",deps=w.assessments.keys.toList())).decisions.single().blocker)
    }
    @Test fun duplicatePendingInflightAndCompletedAreSuppressed() {
        val s=scheduler(); val j=job(s)
        assertEquals(Blocker.DUPLICATE,evaluate(s).decisions.single().blocker)
        assertTrue(s.dispatch(j,world(),200)); assertTrue(s.started(j,world(),200))
        assertEquals(Blocker.DUPLICATE,evaluate(s).decisions.single().blocker)
        assertTrue(s.finished(j,true,world(),200))
        assertEquals(Blocker.DUPLICATE,evaluate(s).decisions.single().blocker)
        assertNotNull(evaluate(s,f=frame("different")).decisions.single().jobId)
    }
    @Test fun utilityRejectsNonfiniteMissingAndZeroDenominator() {
        val t=UtilityTerms(1.0,1.0,1.0,1.0,.5,.5,0.0,0.0,0.0)
        assertEquals(1.0,t.score()!!,0.0)
        for(x in listOf(Double.NaN,Double.POSITIVE_INFINITY,-.1,1.1)) assertNull(t.copy(urgency=x).score())
        assertNull(t.copy(latency=0.0,energy=0.0).score())
        assertNull(t.copy(latency=Double.MIN_VALUE,energy=0.0).score())
    }
    @Test fun rankingAndTieBreakAreDeterministic() {
        repeat(10) {
            val s=scheduler()
            s.evaluate(world(),frame(),resources,200,listOf(Requirement(role,Need.TEXT),Requirement(role,Need.CLASS),Requirement(role,Need.GEOMETRY)))
            assertEquals(Need.CLASS,s.reserve(200,resources)!!.requirement.need)
        }
    }
    @Test fun oldestStarvedJobWinsWithoutChangingUtility() {
        val s=scheduler()
        evaluate(s,r=Requirement(role,Need.TEXT))
        evaluate(s,world(310),Requirement(role,Need.CLASS),frame())
        assertEquals(Need.TEXT,s.reserve(310,resources)!!.requirement.need)
    }
    @Test fun resourcesAndCapacityNeverRelaxEvidence() {
        for(r in listOf(resources.copy(pressure=true),resources.copy(detectorAvailable=false),
            resources.copy(batteryRestricted=true),resources.copy(thermalRestricted=true)))
            assertEquals(Blocker.RESOURCE,evaluate(scheduler(),res=r).decisions.single().blocker)
        assertEquals(Blocker.CAPACITY,evaluate(scheduler(),res=resources.copy(ledgerAvailable=false)).decisions.single().blocker)
        assertEquals(Blocker.CAPACITY,evaluate(scheduler(),world().copy(capacityExhausted=true)).decisions.single().blocker)
    }
    @Test fun finiteBudgetIsChargedOnceAtDispatchAndNeverRefundedAfterIt() {
        val p=ExperimentalSchedulerPolicy(1); val s=scheduler(p=p); val j=job(s)
        assertEquals(1,s.diagnostic().reserved); assertEquals(0,s.diagnostic().consumed)
        assertTrue(s.dispatch(j,world(),200)); assertFalse(s.dispatch(j,world(),200))
        s.cancel(j); s.cancel(j)
        assertEquals(0,s.diagnostic().reserved); assertEquals(1,s.diagnostic().consumed)
        assertEquals(Blocker.BUDGET,evaluate(s,f=frame("new")).decisions.single().blocker)
    }
    @Test fun cancellationBeforeDispatchReleasesReservation() {
        val s=scheduler(); val j=job(s); s.cancel(j); s.cancel(j)
        assertEquals(0,s.diagnostic().reserved); assertEquals(0,s.diagnostic().consumed)
        assertFalse(s.dispatch(j,world(),200))
    }
    @Test fun nativeCancellationDoesNotReleaseReaderOrAllowLateResult() {
        val s=scheduler(); val j=job(s)
        assertTrue(s.dispatch(j,world(),200)); assertTrue(s.started(j,world(),200)); s.cancel(j)
        assertTrue(s.diagnostic().jobs.single().nativeReading)
        evaluate(s,f=frame("next")); assertNull(s.reserve(200,resources))
        assertFalse(s.finished(j,true,world(),200)); assertFalse(s.diagnostic().jobs.first().nativeReading)
        assertNotNull(s.reserve(200,resources))
    }
    @Test fun expiryAndScopeDeadlineFenceLateWork() {
        val s=scheduler(); val j=job(s)
        assertFalse(s.dispatch(j,world(700),700)); assertEquals(1L,s.diagnostic().expired)
        assertFalse(s.bind(scope(world()).second,token,consent,10100))
    }
    @Test fun scopeReplacementDoesNotResetSessionBudget() {
        val p=ExperimentalSchedulerPolicy(1); val s=scheduler(p=p); val j=job(s)
        s.dispatch(j,world(),200); s.invalidate()
        assertTrue(s.bind(scope(world(),p).second,token,consent,200))
        assertEquals(Blocker.BUDGET,evaluate(s,f=frame("next")).decisions.single().blocker)
    }
    @Test fun sessionGenerationConsentAndGoalRevocationFenceJobs() {
        for(mode in 0..4) {
            val s=scheduler(); val j=job(s); val d=scope(world()).second
            when(mode) {
                0 -> assertFalse(s.bind(d,token.copy(session=2),consent,200))
                1 -> assertFalse(s.bind(d,token.copy(generation=2),consent,200))
                2 -> assertFalse(s.bind(d,token,consent.copy(revision=2),200))
                3 -> assertFalse(s.bind(null,token,consent,200))
                4 -> s.close()
            }
            assertFalse(s.dispatch(j,world(),200))
        }
    }
    @Test fun unrelatedWorldRevisionDoesNotInvalidateIndependentWork() {
        val s=scheduler(); val j=job(s)
        assertTrue(s.dispatch(j,world().copy(revision=999),200))
    }
    @Test fun invalidDependencyBlocksDispatch() {
        val w=world(status=Applicability.CURRENT); val s=scheduler(w)
        evaluate(s,w,Requirement(role,Need.CONTINUITY),frame("first",deps=w.assessments.keys.toList()))
        val j=s.reserve(200,resources)!!
        assertFalse(s.dispatch(j,w.copy(assessments=emptyMap()),200))
    }
    @Test fun staleSnapshotsRejectDispatchStartAndCompletion() {
        for(stage in 0..2) {
            val s=scheduler(); val j=job(s)
            if(stage>0) assertTrue(s.dispatch(j,world(),200))
            if(stage>1) assertTrue(s.started(j,world(),200))
            when(stage) {
                0 -> { assertFalse(s.dispatch(j,world(),201)); assertEquals(0,s.diagnostic().consumed) }
                1 -> { assertFalse(s.started(j,world(),201)); assertEquals(0L,s.diagnostic().attempts) }
                2 -> { assertFalse(s.finished(j,true,world(),201)); assertFalse(s.diagnostic().jobs.single().nativeReading) }
            }
        }
    }
    @Test fun dependencyPolicyContradictionAndTransitiveSupportAreRevalidated() {
        val w=world(status=Applicability.CURRENT)
        val deps=w.assessments.keys.toList()
        val root=deps.first { it.predicate==EvidencePredicate.BBOX }
        val support=deps.first { it!=root }
        val linked=w.copy(assessments=w.assessments + (root to w.assessments.getValue(root).copy(supports=listOf(support))))
        val broken=listOf(
            linked.copy(assessments=linked.assessments + (support to linked.assessments.getValue(support).copy(applicability=Applicability.STALE))),
            linked.copy(assessments=linked.assessments + (root to linked.assessments.getValue(root).copy(policy="unresolved"))),
            linked.copy(assessments=linked.assessments + (root to linked.assessments.getValue(root).copy(contradictions=listOf(support)))),
            linked.copy(assessments=linked.assessments - support))
        for(bad in broken) for(stage in 0..3) {
            val s=scheduler(linked)
            if(stage==0) {
                assertEquals(Blocker.DEPENDENCY,evaluate(s,bad,Requirement(role,Need.CONTINUITY),frame("first",deps=listOf(root))).decisions.single().blocker)
                continue
            }
            assertNull(evaluate(s,linked,Requirement(role,Need.CONTINUITY),frame("first",deps=listOf(root))).decisions.single().blocker)
            val j=s.reserve(200,resources)!!
            if(stage>1) assertTrue(s.dispatch(j,linked,200))
            if(stage>2) assertTrue(s.started(j,linked,200))
            when(stage) {
                1 -> assertFalse(s.dispatch(j,bad,200))
                2 -> assertFalse(s.started(j,bad,200))
                3 -> { assertFalse(s.finished(j,true,bad,200)); assertFalse(s.diagnostic().jobs.single().nativeReading) }
            }
        }
    }
    @Test fun foreignSessionSnapshotCannotAuthorizeIndependentJob() {
        val original=world(status=Applicability.CURRENT)
        val foreign=original.copy(objects=original.objects.mapKeys { (id,_) ->
            id.copy(session=EvidenceSession(token.copy(session=2))) })
        val s=scheduler(); val j=job(s)
        assertFalse(s.dispatch(j,foreign,200))
        assertEquals(0,s.diagnostic().consumed)
    }
    @Test fun observationIdReuseCannotSpoofDetectorCaptureProvenance() {
        val w=world(status=Applicability.CURRENT)
        val forged=SchedulerFrame(EvidenceFixtures.capture("first",199),true,500,
            detectorDependencies=w.assessments.keys.toList())
        assertEquals(Blocker.DEPENDENCY,evaluate(scheduler(w),w,Requirement(role,Need.CONTINUITY),forged).decisions.single().blocker)
    }
    @Test fun productionCannotInstallPolicyOrDispatchCompiledGoal() {
        val s=PerceptionScheduler(EvidenceSession(token))
        assertFalse(s.bind(scope(world()).second,token,consent,200))
        assertNull(s.reserve(200,resources)); assertEquals(Blocker.POLICY,s.diagnostic().blocker)
    }
    @Test fun preactivationHistoryContextIsPermanentlyNull() {
        val s=scheduler(); val j=job(s)
        assertEquals(EvidenceContext(),j.evidenceContext)
        s.invalidate(); assertEquals(EvidenceContext(),j.evidenceContext)
    }
    @Test fun immutableMetadataAndDiagnostics() {
        val s=scheduler(); val j=job(s)
        assertThrows(UnsupportedOperationException::class.java) { (j.dependencies as MutableList).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (s.diagnostic().jobs as MutableList).clear() }
    }
    @Test fun cancellationDispatchRaceHasOnlySerializedOutcomes() {
        repeat(40) { index ->
            val s=scheduler(); val j=job(s); val owner=Any()
            val a=Thread { synchronized(owner) { s.dispatch(j,world(),200) } }
            val b=Thread { synchronized(owner) { s.cancel(j) } }
            if(index%2==0) { a.start(); b.start() } else { b.start(); a.start() }
            a.join(); b.join()
            assertFalse(s.applicable(j,world(),200)); assertTrue(s.diagnostic().consumed in 0..1)
            assertEquals(0,s.diagnostic().reserved)
        }
    }

    private fun activeScheduler(w: WorldSnapshot, family: String = "PACK-A", p: ExperimentalSchedulerPolicy = policy): PerceptionScheduler {
        val req = GoalCompiler.compile(family).requirements!!
        val ref = RevisionRef("synthetic-active",1)
        val spec = GoalSpec(ref,token,consent,w.revision,req,emptyList())
        val d = GoalDiagnostic(ref,GoalStatus.ACTIVATED,req,null,spec,emptyList())
        return PerceptionScheduler(EvidenceSession(token),p).also { assertTrue(it.bind(d,token,consent,200)) }
    }
    @Test fun syntheticActiveContextsAndSpatialDependencyUse() {
        for(family in listOf("PACK-A","SORT-B")) {
            val w=world(status=Applicability.CURRENT); val s=activeScheduler(w,family)
            val d=evaluate(s,w,Requirement(role,Need.IMAGE_RELATION),frame("first",deps=w.assessments.keys.toList()))
            assertEquals(Operation.SPATIAL,d.decisions.single().operation)
            val j=s.reserve(200,resources)!!
            assertEquals(RevisionRef("synthetic-active",1),j.evidenceContext.goal)
            assertTrue(s.dispatch(j,w,200)); assertTrue(s.started(j,w,200)); assertTrue(s.finished(j,true,w,200))
        }
    }
    @Test fun sessionBoundaryPausePermissionAndStopKeepProductionClosed() {
        var now=100L
        val b=com.beside.core.safety.SessionBoundary({now})
        b.start(); b.foreground(true); b.permissions(true); b.enableCamera(true)
        b.submitGoal("PACK-A")
        assertEquals(Blocker.POLICY,b.schedulePerception(null,resources)!!.blocker)
        b.pause(); b.resume(); b.enableCamera(true); now++
        assertEquals(0,b.schedulePerception(null,resources)!!.consumed)
        b.permissions(false); assertEquals(0,b.schedulerDiagnostics()!!.consumed)
        b.stop(); assertNull(b.schedulerDiagnostics())
    }
    @Test fun pendingQueueIsBoundedAndLatestFrameSupersedesOnlyUnstartedWork() {
        val s=activeScheduler(world())
        val reqs=(0..40).map { Requirement(EntityRole("synthetic-$it",RoleKind.ITEM),Need.CLASS) }
        val d=s.evaluate(world(),frame(),resources,200,reqs)
        assertEquals(16,d.jobs.size); assertEquals(25,d.decisions.count { it.blocker==Blocker.QUEUE })
        val j=s.reserve(200,resources)!!; assertTrue(s.dispatch(j,world(),200)); assertTrue(s.started(j,world(),200))
        evaluate(s,f=frame("new"))
        assertTrue(s.diagnostic().jobs.first().nativeReading)
        assertTrue(s.diagnostic().jobs.count { it.state==JobState.PENDING }<=16)
    }
    @Test fun deterministicMatchedSchedulerExperiment() {
        val rows=ArrayList<String>()
        rows.add("scenario\tpolicy\ttick\toperation\tdeficiency\tblocker\texecuted\tnecessary\tmissed\tunresolved\tsuccess\tconsumed\tcancelled\texpired\tevidence_records\tlatency_ns\theap_used_bytes")
        val scenarios=listOf("stable","sufficient","missing_text","duplicate_labels","movement","stale",
            "camera_motion","incorrect","pressure","budget","cancelled","expired","tracking","spatial")
        for(name in scenarios) for(baseline in listOf(true,false)) {
            val p=ExperimentalSchedulerPolicy(if(name=="budget") 3 else 32)
            val s=activeScheduler(world(),p=p)
            val outputLedger=EvidenceLedger(EvidenceSession(token))
            for(tick in 0 until 20) {
                val now=200L+tick*10
                val state=when(name) {
                    "stable" -> if(tick==0) null else Applicability.CURRENT
                    "sufficient" -> Applicability.CURRENT
                    "movement","stale" -> if(tick in listOf(0,8,16)) Applicability.STALE else Applicability.CURRENT
                    "camera_motion" -> if(tick in listOf(0,8,16)) Applicability.INVALIDATED else Applicability.CURRENT
                    "incorrect" -> Applicability.CONTRADICTED
                    "tracking","spatial" -> Applicability.CURRENT
                    else -> null
                }
                val geometryWork=name in listOf("tracking","spatial")
                val w=world(now,state,ambiguous=name=="duplicate_labels",captureTime=if(geometryWork) now-2 else 100)
                val need=when(name) { "missing_text" -> Need.TEXT; "duplicate_labels" -> Need.IDENTITY
                    "tracking" -> Need.CONTINUITY; "spatial" -> Need.IMAGE_RELATION; else -> Need.CLASS }
                val r=Requirement(role,need,diversity=if(baseline) Diversity(afterElapsedNs=now-3) else Diversity())
                val res=if(name=="pressure" && tick%2==0) resources.copy(pressure=true) else resources
                val originalFrame=frame(if(name in listOf("tracking","spatial")) "first" else "$name-$tick",now,
                    deps=if(name in listOf("tracking","spatial")) w.assessments.keys.toList() else emptyList())
                val f=when {
                    name=="expired" -> SchedulerFrame(originalFrame.capture,true,now+5,originalFrame.rois)
                    geometryWork -> SchedulerFrame(EvidenceFixtures.capture("first",now-2),true,now+500,
                        originalFrame.rois,originalFrame.detectorDependencies)
                    else -> originalFrame
                }
                val d=evaluate(s,w,r,f,res).decisions.single()
                val needed=state!=Applicability.CURRENT || need!=Need.CLASS
                var executed=0; var success=0
                val j=s.reserve(now,res)
                if(j!=null) {
                    if(name=="cancelled") s.cancel(j)
                    else if(name=="expired") { assertFalse(s.dispatch(j,w,now+5)) }
                    else if(s.dispatch(j,w,now) && s.started(j,w,now)) {
                        executed=1
                        if(s.finished(j,true,w,now)) {
                            // Same synthetic adapter output for both policies at each selected observation.
                            val c=EvidenceFixtures.capture("output-$name-$tick",now-2)
                            val detection=EvidenceFixtures.detections(c,pair=true)
                            val detectorRecords=EvidenceFixtures.normalize(c,detection)
                            val tracks=TrackingResult.Candidates(detection.observation,listOf(TrackCandidateState(
                                TrackId(token,1,"synthetic"),TrackLifecycle.TENTATIVE,TrackVisibility.VISIBLE,
                                EvidenceFixtures.box,null,c.captureNs,listOf(ObservationLink(c.observationId,
                                    TrackingInputs.candidateId(detection.detections.first()))),setOf(TrackUncertainty.IDENTITY_UNVERIFIED))),emptyList(),"synthetic")
                            val payload=when(j.operation) {
                                Operation.DETECT -> detectorRecords
                                Operation.OCR_ROI -> {
                                    val request=OcrRequest("ocr-$tick",OcrObservation(c.observationId,token,c.captureNs,
                                        c.captureClockDomain,c.receivedElapsedNs),80,80,PixelRegion(1,1,10,10),0,now+100,true)
                                    (EvidenceNormalizer.ocr(c,OcrCandidateMapper.map(request,listOf(RawOcrLine("R1",null,null)),now)
                                        as OcrResult.Candidates,null) as NormalizedEvidence.Batch).records
                                }
                                Operation.TRACK -> detectorRecords + (EvidenceNormalizer.tracking(c,detection,tracks,null) as NormalizedEvidence.Batch).records
                                Operation.SPATIAL -> detectorRecords + (EvidenceNormalizer.image(c,detection,
                                    SpatialProcessor({now}) {true}.evaluate(detection,tracks,detection.observation) as SpatialResult.Candidates,
                                    null) as NormalizedEvidence.Batch).records
                            }
                            val admission=outputLedger.admit(token,payload,{now}) {true}
                            assertNull(admission.rejection)
                            success=if(name=="incorrect") 0 else 1
                        }
                    }
                }
                val miss=if(needed && d.blocker==null && name !in listOf("cancelled","expired") && executed==0) 1 else 0
                assertEquals(0,miss)
                val unresolved=if(needed && success==0) 1 else 0
                val diag=s.diagnostic()
                val heap=Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory()
                rows.add(listOf(name,if(baseline) "fixed-cadence" else "selective",tick,d.operation,d.deficiency,d.blocker,
                    executed,if(needed) 1 else 0,miss,unresolved,success,diag.consumed,diag.cancelled,diag.expired,
                    outputLedger.diagnostics().size,diag.latencyNs,heap).joinToString("\t"))
            }
        }
        val output=File("build/scheduler-experiment.tsv"); output.parentFile.mkdirs(); output.writeText(rows.joinToString("\n")+"\n")
    }
}
