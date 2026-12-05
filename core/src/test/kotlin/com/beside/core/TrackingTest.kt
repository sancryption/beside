package com.beside.core

import com.beside.core.detection.*
import com.beside.core.ocr.*
import com.beside.core.safety.CaptureToken
import com.beside.core.tracking.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.sin

class TrackingTest {
    private val token=CaptureToken("tracking-fixtures",1,1)
    private var now=1L
    private var allowed=true
    private val policy=TrackingPolicy(.15f,.6f,.2,.0,.06,2,500_000_000,1_500_000_000,100_000_000,128,64,10000)
    private fun tracker(p: TrackingPolicy=policy)=SessionCandidateTracker(token,p,{now},{allowed},"deterministic-fixture")
    private fun c(id: String,x: Double,y: Double=.3,score: Float=.9f,labels: Set<String> = emptySet(),cls: Int=0)=
        TrackingCandidate(id,cls,score,ImageBox(x,y,x+.08,y+.08),labels)
    private fun frame(t: Long, vararg cs: TrackingCandidate)=TrackingFrame(
        DetectionObservation("observation-$t",token,0,1000,t,"sensor-domain"),cs.toList())
    private fun result(t: SessionCandidateTracker,f: TrackingFrame)=t.update(f) as TrackingResult.Candidates
    private fun visible(r: TrackingResult.Candidates)=r.tracks.filter { it.visibility==TrackVisibility.VISIBLE }
    private fun id(r: TrackingResult.Candidates,candidate: String)=visible(r).single { it.supports.last().candidateId==candidate }.id
    private fun rejected(t: SessionCandidateTracker,f: TrackingFrame,reason: TrackingFailure)=
        assertEquals(TrackingResult.Rejected(reason),t.update(f))

    @Test fun multipleMovingObjectsKeepOneToOneContinuityWithCaptureTimePrediction() {
        val t=tracker();val a=result(t,frame(0,c("a",.1),c("b",.7)))
        val b=result(t,frame(100_000_000,c("x",.15),c("y",.65)))
        val d=result(t,frame(200_000_000,c("q",.2),c("r",.6)))
        assertEquals(id(a,"a"),id(b,"x"));assertEquals(id(a,"b"),id(d,"r"))
        assertTrue(visible(d).all { it.lifecycle==TrackLifecycle.CONFIRMED })
        assertEquals(2,visible(d).map { it.id }.distinct().size)
        assertTrue(d.tracks.all { TrackUncertainty.IDENTITY_UNVERIFIED in it.uncertainty })
    }
    @Test fun lowScoreSecondStageRecoversContinuityButCannotCreateTracks() {
        val t=tracker();val a=result(t,frame(0,c("a",.1)))
        val b=result(t,frame(100_000_000,c("weak",.12,score=.25f),c("noise",.7,score=.2f)))
        assertEquals(id(a,"a"),id(b,"weak"));assertEquals(1,b.tracks.size)
        assertTrue(visible(result(tracker(),frame(0,c("noise",.2,score=.2f)))).isEmpty())
    }
    @Test fun highScorePassTakesPrecedenceOverNearbyWeakDistractor() {
        val t=tracker();val a=result(t,frame(0,c("a",.1)))
        val b=result(t,frame(100_000_000,c("high",.12),c("weak",.1,score=.3f)))
        assertEquals(id(a,"a"),id(b,"high"));assertEquals(1,visible(b).size)
    }
    @Test fun crossingTrajectoriesWithSeparationUseVelocityNotListPosition() {
        val t=tracker();val first=result(t,frame(0,c("a",.1),c("b",.7)))
        result(t,frame(100_000_000,c("a",.2),c("b",.6)))
        result(t,frame(200_000_000,c("a",.3),c("b",.5)))
        // Distinct captures on either side of crossing; exact overlap is separately ambiguous.
        val last=result(t,frame(400_000_000,c("b",.3),c("a",.5)))
        assertEquals(id(first,"a"),id(last,"a"));assertEquals(id(first,"b"),id(last,"b"))
    }
    @Test fun indistinguishableCrossingSplitsRatherThanForcingIdentity() {
        val t=tracker();val first=result(t,frame(0,c("a",.25),c("b",.45)))
        val last=result(t,frame(100_000_000,c("x",.35),c("y",.35)))
        assertEquals(2,visible(last).size)
        assertTrue(last.tracks.filter { it.id in first.tracks.map { it.id } }.all { it.lifecycle==TrackLifecycle.LOST })
        assertTrue(visible(last).all { TrackUncertainty.SUSPECTED_SWITCH in it.uncertainty })
    }
    @Test fun oneDetectionCannotContinueTwoSimilarTracks() {
        val t=tracker();result(t,frame(0,c("a",.3),c("b",.4)))
        val r=result(t,frame(100_000_000,c("middle",.35)))
        assertEquals(1,visible(r).size)
        assertTrue(r.tracks.take(2).all { TrackUncertainty.ASSOCIATION_AMBIGUOUS in it.uncertainty })
    }
    @Test fun temporaryOcclusionCreatesNewUnverifiedTrackAndNeverProvesRemoval() {
        val t=tracker();val first=result(t,frame(0,c("a",.2)))
        val gap=result(t,frame(100_000_000))
        assertEquals(TrackLifecycle.LOST,gap.tracks.single().lifecycle)
        assertEquals(TrackVisibility.NOT_VISIBLE,gap.tracks.single().visibility)
        val returned=result(t,frame(200_000_000,c("a",.2)))
        assertNotEquals(id(first,"a"),id(returned,"a"))
        assertEquals(TrackLifecycle.LOST,returned.tracks.first().lifecycle)
    }
    @Test fun expiredReappearanceGetsNewIdAndExplicitEvidenceLinkWithoutMerging() {
        val t=tracker();val first=result(t,frame(0,c("a",.2)))
        result(t,frame(100_000_000))
        val expired=result(t,frame(1_600_000_000))
        assertEquals(TrackLifecycle.EXPIRED,expired.tracks.single().lifecycle)
        val f=frame(1_700_000_000,c("again",.2))
        val support=ReassociationSupport(id(first,"a"),"again","observation-0",f.observation.observationId,listOf("evidence-distinctive-label","evidence-view"))
        val r=result(t,f.copy(reassociation=listOf(support)))
        assertNotEquals(id(first,"a"),id(r,"again"))
        assertEquals(id(first,"a"),r.reassociation.single().previousTrack)
        assertEquals(id(r,"again"),r.reassociation.single().newTrack)
        assertEquals(TrackLifecycle.EXPIRED,r.tracks.first().lifecycle)
    }
    @Test fun offCameraSwapWithIdenticalTextCannotReuseIdentity() {
        val t=tracker();val first=result(t,frame(0,c("a",.3,labels=setOf("SAME"))))
        result(t,frame(100_000_000))
        val swapped=result(t,frame(200_000_000,c("a",.3,labels=setOf("SAME"))))
        assertNotEquals(id(first,"a"),id(swapped,"a"));assertTrue(swapped.reassociation.isEmpty())
    }
    @Test fun cameraMovementInvalidatesMotionAndSplitsEvenIdenticalBoxes() {
        val t=tracker();val first=result(t,frame(0,c("a",.3)))
        val moved=result(t,frame(100_000_000,c("a",.3)).copy(cameraMoved=true))
        assertNotEquals(id(first,"a"),id(moved,"a"))
        assertTrue(moved.tracks.all { TrackUncertainty.CAMERA_MOVED in it.uncertainty && it.predictedBox==null })
    }
    @Test fun motionAndClassGatesPreventImpossibleMatches() {
        val t=tracker();val first=result(t,frame(0,c("a",.1)))
        val r=result(t,frame(100_000_000,c("far",.8),c("class",.1,cls=1)))
        assertTrue(visible(r).none { it.id==id(first,"a") })
    }
    @Test fun outOfFramePredictionDoesNotClampIntoVisibleTrack() {
        val t=tracker();result(t,frame(0,c("a",.7)))
        val prior=result(t,frame(100_000_000,c("a",.8)))
        val r=result(t,frame(300_000_000,c("edge",.9)))
        assertEquals(TrackLifecycle.LOST,r.tracks.single { it.id==id(prior,"a") }.lifecycle)
        assertNull(r.tracks.first().predictedBox)
    }
    @Test fun duplicateLabelsRemainUnverifiedAndConflictingLabelsSplitContinuity() {
        val t=tracker();val first=result(t,frame(0,c("a",.1,labels=setOf("BOX")),c("b",.7,labels=setOf("BOX"))))
        assertTrue(first.tracks.all { TrackUncertainty.DUPLICATE_LABEL in it.uncertainty })
        val conflict=result(t,frame(100_000_000,c("a",.1,labels=setOf("BAG")),c("b",.7,labels=setOf("BOX"))))
        assertNotEquals(id(first,"a"),id(conflict,"a"));assertEquals(id(first,"b"),id(conflict,"b"))
        assertTrue(TrackUncertainty.CONFLICTING_LABEL in conflict.tracks.first().uncertainty)
        val multi=result(tracker(),frame(0,c("a",.1,labels=setOf("BOX","BAG"))))
        assertTrue(TrackUncertainty.CONFLICTING_LABEL in multi.tracks.single().uncertainty)
    }
    @Test fun staleDelayedDuplicateAndForeignClockFramesDoNotAdvanceState() {
        val t=tracker();result(t,frame(100,c("a",.1)))
        rejected(t,frame(99,c("a",.1)),TrackingFailure.STALE)
        rejected(t,frame(100,c("a",.1)),TrackingFailure.STALE)
        rejected(t,frame(101).copy(observation=frame(101).observation.copy(observationId="observation-100")),TrackingFailure.STALE)
        rejected(t,frame(101).copy(observation=frame(101).observation.copy(captureClockDomainId="other")),TrackingFailure.CLOCK_DOMAIN)
        assertEquals(TrackLifecycle.CONFIRMED,visible(result(t,frame(101,c("a",.1)))).single().lifecycle)
    }
    @Test fun expiredCancelledAndWrongSessionInputsFailClosed() {
        val t=tracker();now=1000;rejected(t,frame(0),TrackingFailure.EXPIRED)
        now=1;allowed=false;rejected(t,frame(0),TrackingFailure.CANCELLED)
        allowed=true;rejected(t,frame(0).copy(observation=frame(0).observation.copy(token=token.copy(session=2))),TrackingFailure.CANCELLED)
        t.close();rejected(t,frame(0),TrackingFailure.CANCELLED)
    }
    @Test fun cancellationAndExpiryDuringAssociationCommitNothing() {
        var calls=0
        val t=SessionCandidateTracker(token,policy,{1},{++calls<2})
        rejected(t,frame(0,c("a",.1)),TrackingFailure.CANCELLED)
        var tick=0L
        val deadline=SessionCandidateTracker(token,policy,{tick.also { tick+=1000 }},{true})
        rejected(deadline,frame(0,c("a",.1)),TrackingFailure.EXPIRED)
    }
    @Test fun resourceOverflowIsAtomicAndExpiredSlotsCanBeReusedWithNewIds() {
        val t=tracker(policy.copy(maxTracks=1));val a=result(t,frame(0,c("a",.1)))
        rejected(t,frame(100,c("x",.7)),TrackingFailure.RESOURCE_LIMIT)
        assertEquals(id(a,"a"),id(result(t,frame(100,c("a",.1))),"a"))
        val r=result(t,frame(2_000_000_000,c("new",.7)))
        assertNotEquals(id(a,"a"),id(r,"new"));assertEquals(1,r.tracks.size)
    }
    @Test fun invalidScoresDuplicateIdsUnsupportedEvidenceAndJobBudgetReject() {
        val t=tracker(policy.copy(maxObservations=1))
        rejected(t,frame(0,c("a",.1,score=Float.NaN)),TrackingFailure.INVALID_INPUT)
        rejected(t,frame(0,c("a",.1),c("a",.3)),TrackingFailure.INVALID_INPUT)
        val f=frame(0,c("a",.1))
        rejected(t,f.copy(reassociation=listOf(ReassociationSupport(TrackId(token,9,"foreign"),"a","old","observation-0",listOf("e")))),TrackingFailure.INVALID_INPUT)
        result(t,f);rejected(t,frame(1),TrackingFailure.RESOURCE_LIMIT)
    }
    @Test fun detectorOcrIntegrationRequiresExactCaptureAndKeepsLabelsPrivate() {
        val d=DetectionCandidate(0,.9f,ImageBox(.1,.1,.9,.9),7)
        val obs=frame(0).observation
        val batch=DetectionResult.Candidates(obs,DetectorArtifact("fixture","a".repeat(64),"fixture",DetectorEncoding.YOLOX_GRID,32,1),
            DetectionPolicy(.1f,.5f,10,10),DetectionImageMapping(100,100,32,true),1,listOf(d),0,0)
        val o=OcrObservation(obs.observationId,token,0,obs.captureClockDomainId,0)
        val req=OcrRequest("ocr",o,100,100,PixelRegion(0,0,100,100),0,1000,true,
            listOf(OcrObjectRegion(TrackingInputs.candidateId(d),obs.observationId,d.box)))
        val read=OcrCandidateMapper.map(req,listOf(RawOcrLine("private-label",PixelRegion(20,20,40,40),.9f)),1) as OcrResult.Candidates
        val input=TrackingInputs.fromDetection(batch,read)
        assertEquals(setOf("private-label"),input.candidates.single().labels)
        assertFalse(input.toString().contains("private-label"))
        assertThrows(IllegalArgumentException::class.java) { TrackingInputs.fromDetection(batch.copy(observation=obs.copy(captureTimestampNs=1)),read) }
    }
    @Test fun assignmentMinimizesGlobalCostRatherThanGreedyFirstChoice() {
        val a=minimumAssignment(arrayOf(doubleArrayOf(.1,.2,3.0,3.0),doubleArrayOf(.11,2.0,3.0,3.0)))
        assertArrayEquals(intArrayOf(1,0),a)
    }
    @Test fun expiredOcrSupportAndReceiptAgeAreRejectedWithoutConsumingCapture() {
        val t=tracker()
        rejected(t,frame(0,c("a",.1)).copy(supportDeadlineElapsedNs=1),TrackingFailure.EXPIRED)
        val a=result(t,frame(0,c("a",.1)))
        assertEquals(1L,id(a,"a").sequence)
        now=100_000_001
        val f=frame(1).copy(observation=frame(1).observation.copy(deadlineNs=200_000_000))
        rejected(t,f,TrackingFailure.EXPIRED)
    }
    @Test fun gapWithoutEmptyFrameAndSessionGenerationCannotPreserveIdentity() {
        val t=tracker();val a=result(t,frame(0,c("a",.1)))
        val b=result(t,frame(600_000_000,c("a",.1)))
        assertNotEquals(id(a,"a"),id(b,"a"))
        val other=SessionCandidateTracker(token.copy(generation=2),policy,{1},{true})
        rejected(other,frame(0),TrackingFailure.CANCELLED)
    }
    @Test fun independentInstancesCannotReuseTrackIdsWithinTheSameCaptureToken() {
        val a=SessionCandidateTracker(token,policy,{1},{true})
        val b=SessionCandidateTracker(token,policy,{1},{true})
        assertNotEquals(id(result(a,frame(0,c("a",.1))),"a"),id(result(b,frame(0,c("a",.1))),"a"))
    }
    @Test fun deterministicReplayAndReproducibleSyntheticTrackingExperiment() {
        fun replay(): List<List<Pair<TrackId,TrackLifecycle>>> {
            val t=tracker()
            return (0..20).map { step -> result(t,frame(step*100_000_000L,c("a",.1+step*.005),c("b",.7-step*.005))).tracks.map { it.id to it.lifecycle } }
        }
        assertEquals(replay(),replay())
        val t=tracker();val durations=mutableListOf<Long>();val ids=mutableMapOf<String,TrackId>()
        var switches=0;var lost=0;var associations=0
        repeat(1020) { step ->
            val cs=(0 until 16).map { i -> c("object-$i",.08+(i%4)*.22+sin(step*.03+i)*.008,.05+(i/4)*.22) }
            val f=frame(step*20_000_000L,*cs.toTypedArray())
            val start=System.nanoTime();val r=result(t,f);val elapsed=System.nanoTime()-start
            if(step>=20) durations.add(elapsed)
            visible(r).forEach { track ->
                val name=track.supports.last().candidateId;val previous=ids.put(name,track.id)
                if(previous!=null) { associations++;if(previous!=track.id) switches++ }
            }
            lost+=r.tracks.count { it.lifecycle==TrackLifecycle.LOST }
        }
        val sorted=durations.sorted()
        assertEquals(0,switches);assertEquals(0,lost);assertEquals(16304,associations)
        println("TRK_EXPERIMENT fixture=separated-sine-16-v1 frames=1020 warmup=20 timed=1000 associations=$associations switches=$switches lost=$lost p50_ns=${sorted[499]} p95_ns=${sorted[949]} max_ns=${sorted.last()} policy=${policy.version} java=${System.getProperty("java.version")} os=${System.getProperty("os.name")} arch=${System.getProperty("os.arch")}")
    }
}
