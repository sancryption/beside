package com.beside.core

import com.beside.core.evidence.*
import com.beside.core.world_model.*
import com.beside.core.tracking.*
import com.beside.core.safety.*
import com.beside.core.detection.*
import com.beside.core.spatial.*
import com.beside.core.ocr.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class WorldModelTest {
    private val token = EvidenceFixtures.token
    private val session = EvidenceSession(token)
    private val current = object : FreshnessPolicy {
        override val reference = "test-only-explicit-current"
        override fun assess(record: EvidenceRecord, atElapsedNs: Long) = Applicability.CURRENT
    }
    private fun batch(name: String, tick: Long, track: Long = 1, state: TrackLifecycle = TrackLifecycle.CONFIRMED,
        flags: Set<TrackUncertainty> = setOf(TrackUncertainty.IDENTITY_UNVERIFIED), pair: Boolean = false,
        box: ImageBox = EvidenceFixtures.box): NormalizedEvidence.Batch {
        val c = EvidenceFixtures.capture(name,tick)
        val original = EvidenceFixtures.detections(c, 100000, pair)
        val d = original.copy(detections = original.detections.mapIndexed { i,v -> if(i==0) v.copy(box=box) else v })
        val t = TrackCandidateState(TrackId(token,track,"test-tracker"),state,
            if(state in setOf(TrackLifecycle.LOST,TrackLifecycle.EXPIRED)) TrackVisibility.NOT_VISIBLE else TrackVisibility.VISIBLE,
            box,null,c.captureNs,listOf(ObservationLink(name,TrackingInputs.candidateId(d.detections.first()))),flags)
        val detector = if(state in setOf(TrackLifecycle.LOST,TrackLifecycle.EXPIRED)) emptyList() else EvidenceFixtures.normalize(c,d)
        val tracking = EvidenceNormalizer.tracking(c,d,TrackingResult.Candidates(d.observation,listOf(t),emptyList(),"test-policy"),null) as NormalizedEvidence.Batch
        return NormalizedEvidence.Batch(c,detector+tracking.records)
    }
    private fun commit(ledger: EvidenceLedger,b: NormalizedEvidence.Batch) {
        assertNull(ledger.admit(token,b.records,{b.capture.receivedElapsedNs+5}){true}.rejection)
    }
    @Test fun registrationMovementReplayAndHistoricalImmutability() {
        val ledger=EvidenceLedger(session); val world=SessionWorldModel(session,current)
        val one=batch("one",100); commit(ledger,one)
        val first=world.refresh(ledger,110,token); val obj=first.objects.values.single()
        val old=ledger[one.records.first().id]
        assertNotNull(obj.currentGeometry)
        val two=batch("two",200,box=ImageBox(.25,.2,.35,.3)); commit(ledger,two)
        val second=world.refresh(ledger,210,token)
        assertEquals(obj.id,second.objects.values.single().id)
        assertEquals("two",second.objects.values.single().lastSeenGeometry!!.record.evidence.capture.observationId)
        assertEquals(Applicability.STALE,second.assessments[one.records[1].id]!!.applicability)
        assertEquals(old,ledger[one.records.first().id])
        assertEquals("one",obj.lastSeenGeometry!!.record.evidence.capture.observationId)
        assertEquals(second.revision,world.refresh(ledger,210,token).revision)
        val replay=SessionWorldModel(session,current).refresh(ledger,210,token)
        assertEquals(second.objects,replay.objects)
        assertEquals(second.assessments,replay.assessments)
        assertThrows(UnsupportedOperationException::class.java) { (second.objects as MutableMap).clear() }
    }
    @Test fun missingDetectionsAreNotLossButExplicitLossAndExpiryNeverResurrect() {
        val l=EvidenceLedger(session); val w=SessionWorldModel(session,current)
        commit(l,batch("one",100)); val first=w.refresh(l,110,token).objects.keys.single()
        val unchanged=w.refresh(l,120,token); assertEquals(TrackLifecycle.CONFIRMED,unchanged.objects[first]!!.lifecycle)
        commit(l,batch("lost",200,state=TrackLifecycle.LOST))
        val lost=w.refresh(l,210,token).objects[first]!!
        assertEquals(TrackVisibility.NOT_VISIBLE,lost.visibility); assertNull(lost.currentGeometry); assertNotNull(lost.lastSeenGeometry)
        commit(l,batch("expired",300,state=TrackLifecycle.EXPIRED)); w.refresh(l,310,token)
        commit(l,batch("again",400)); val again=w.refresh(l,410,token)
        assertEquals(2,again.objects.size); assertEquals(TrackLifecycle.EXPIRED,again.objects[first]!!.lifecycle)
        assertEquals(again.objects,SessionWorldModel(session,current).refresh(l,410,token).objects)
    }
    @Test fun unresolvedPolicyExactExpiryAndPause() {
        val l=EvidenceLedger(session); val w=SessionWorldModel(session)
        commit(l,batch("one",100))
        val s=w.refresh(l,110,token); assertTrue(s.assessments.values.all{it.applicability==Applicability.UNKNOWN})
        assertNull(s.objects.values.single().currentGeometry)
        assertTrue(w.refresh(l,99999,token).assessments.values.all{it.applicability==Applicability.UNKNOWN})
        assertTrue(w.refresh(l,100000,token).assessments.values.all{it.applicability==Applicability.EXPIRED})
        assertTrue(w.refresh(l,100001,token.copy(generation=2)).assessments.values.all{it.applicability==Applicability.INVALIDATED})
    }
    @Test fun lateObservationCannotRegressGeometry() {
        val l=EvidenceLedger(session); val w=SessionWorldModel(session,current)
        commit(l,batch("new",300)); w.refresh(l,310,token)
        val old=batch("old",100)
        assertNull(l.admit(token,old.records,{320}){true}.rejection)
        val s=w.refresh(l,330,token)
        assertEquals("new",s.objects.values.single().lastSeenGeometry!!.record.evidence.capture.observationId)
    }
    @Test fun ambiguityAndUnknownContinuityRetainSeparateHypotheses() {
        for(flag in listOf(TrackUncertainty.SUSPECTED_SWITCH,TrackUncertainty.CAMERA_CONTINUITY_UNKNOWN,TrackUncertainty.ASSOCIATION_AMBIGUOUS)) {
            val l=EvidenceLedger(session); val w=SessionWorldModel(session,current)
            commit(l,batch("one",100)); w.refresh(l,110,token)
            commit(l,batch("two",200,flags=setOf(flag))); val s=w.refresh(l,210,token)
            assertEquals(2,s.objects.size); assertEquals(IdentityStatus.AMBIGUOUS,s.objects.values.last().identity)
            assertNull(s.objects.values.last().currentGeometry)
        }
    }
    @Test fun contradictionsAreSymmetricAndDoNotSelectHigherScore() {
        val l=EvidenceLedger(session); val w=SessionWorldModel(session,current)
        val b=batch("one",100)
        val original=b.records.first()
        val conflict=original.copy(id=original.id.copy(producerKey="other"),value=EvidenceValue.Text("bottle"),rawScore=original.rawScore!!.copy(value=.99))
        commit(l,b.copy(records=b.records+conflict))
        val s=w.refresh(l,110,token)
        for(id in listOf(original.id,conflict.id)) {
            assertEquals(Applicability.CONTRADICTED,s.assessments[id]!!.applicability)
            assertNull(s.assessments[id]!!.value)
        }
        assertEquals(2,s.objects.values.single().classes.size)
    }
    @Test fun dependencyInvalidationAndCameraMotionPreserveHistory() {
        val l=EvidenceLedger(session); val w=SessionWorldModel(session,current)
        val b=batch("one",100); commit(l,b); w.refresh(l,110,token)
        w.invalidate(listOf(b.records[1].id),InvalidationReason.EXPLICIT)
        val s=w.refresh(l,120,token)
        assertEquals(Applicability.INVALIDATED,s.assessments[b.records.last().id]!!.applicability)
        assertNull(s.objects.values.single().currentGeometry)
        assertNotNull(s.objects.values.single().lastSeenGeometry)
        w.invalidateGeometry(InvalidationReason.CAMERA_MOVED)
        assertEquals(b.records.size,l.diagnostics().size)
    }
    @Test fun policyExpiredSupportCannotLeaveDependentVisibilityCurrent() {
        val l = EvidenceLedger(session)
        val b = batch("one", 100)
        commit(l, b)
        val policy = object : FreshnessPolicy {
            override val reference = "test-only-box-expiry"
            override fun assess(record: EvidenceRecord, atElapsedNs: Long) =
                if (record.evidence.id.predicate == EvidencePredicate.BBOX && atElapsedNs >= 120)
                    Applicability.EXPIRED else Applicability.CURRENT
        }
        val w = SessionWorldModel(session, policy)
        val before = w.refresh(l, 110, token)
        assertEquals(TrackVisibility.VISIBLE, before.objects.values.single().visibility)
        val after = w.refresh(l, 120, token)
        assertEquals(Applicability.EXPIRED, after.assessments.getValue(b.records[1].id).applicability)
        assertEquals(Applicability.EXPIRED, after.assessments.getValue(b.records.last().id).applicability)
        assertNull(after.assessments.getValue(b.records.last().id).value)
        assertEquals(TrackVisibility.UNKNOWN, after.objects.values.single().visibility)
        assertEquals(TrackVisibility.VISIBLE, before.objects.values.single().visibility)
        assertEquals(after.assessments, SessionWorldModel(session, policy).refresh(l, 120, token).assessments)
    }

    @Test fun boundedCapacityForeignSourceAndDelete() {
        val l=EvidenceLedger(session); val w=SessionWorldModel(session,current,maxObjects=1)
        commit(l,batch("one",100,pair=true)); val s=w.refresh(l,110,token)
        assertEquals(1,s.objects.size); assertTrue(s.capacityExhausted)
        assertNull(s.objects.values.single().currentGeometry)
        assertThrows(IllegalArgumentException::class.java) { w.refresh(EvidenceLedger(EvidenceSession("other",1)),120,token) }
        l.delete(); assertTrue(w.refresh(l,130,token).objects.isEmpty())
        assertTrue(w.refresh(EvidenceLedger(session),140,token).objects.isEmpty())
    }
    @Test fun sessionStopRaceAndResumeFence() {
        var now=100L
        val boundary=SessionBoundary({now},namespace=token.processNamespace)
        boundary.start(); boundary.permissions(true); boundary.foreground(true); boundary.enableCamera(true)
        now=110; assertNull(boundary.admitEvidence(token,batch("one",100)){true}.rejection)
        assertEquals(1,boundary.worldSnapshot()!!.objects.size)
        boundary.pause(); assertTrue(boundary.worldSnapshot()!!.assessments.values.all{it.applicability==Applicability.INVALIDATED})
        boundary.resume(); boundary.enableCamera(true)
        assertEquals(EvidenceRejection.CANCELLED,boundary.admitEvidence(token,batch("late",100)){true}.rejection)
        val go=CountDownLatch(1)
        val worker=thread { go.await(); boundary.admitEvidence(token,batch("late",100)){true} }
        boundary.stop(); go.countDown(); worker.join()
        assertNull(boundary.worldSnapshot()); assertNull(boundary.evidenceDiagnostics())
    }
    @Test fun textAssociationsPreserveDuplicateAmbiguousAndConflictingLines() {
        val l=EvidenceLedger(session); val w=SessionWorldModel(session,current)
        val b=batch("one",100,pair=true); commit(l,b)
        val c=b.capture
        val req=OcrRequest("r",OcrObservation(c.observationId,token,c.captureNs,c.captureClockDomain,c.receivedElapsedNs),
            80,80,PixelRegion(0,0,80,80),0,900,true,
            listOf(OcrObjectRegion("row-0-class-0",c.observationId,EvidenceFixtures.box),
                OcrObjectRegion("row-1-class-1",c.observationId,EvidenceFixtures.second)))
        val lines=listOf(
            OcrTextCandidate("A",null,null,listOf("row-0-class-0","row-1-class-1"),setOf(OcrUncertainty.ASSOCIATION_AMBIGUOUS)),
            OcrTextCandidate("A",null,null,listOf("row-1-class-1"),setOf(OcrUncertainty.DUPLICATE_LABEL)),
            OcrTextCandidate("B",null,null,listOf("row-0-class-0"),setOf(OcrUncertainty.IDENTITY_UNVERIFIED)))
        val normalized=EvidenceNormalizer.ocr(c,OcrResult.Candidates(req,110,lines,emptySet()),null) as NormalizedEvidence.Batch
        assertNull(l.admit(token,normalized.records,{120}){true}.rejection)
        val s=w.refresh(l,130,token)
        assertEquals(2,s.objects.size)
        assertTrue(s.objects.values.all{it.text.size==2})
        assertTrue(s.objects.values.all{it.identity!=IdentityStatus.AMBIGUOUS || it.currentGeometry==null})
        assertTrue(s.objects.values.all{it.text.all{t->t.record.evidence.detail is EvidenceDetail.TextRegion}})
    }

    @Test fun imageAndTableRelationsDependOnBoxesAndTransformValidity() {
        val l=EvidenceLedger(session); val w=SessionWorldModel(session,current)
        val c=EvidenceFixtures.capture(); val d=EvidenceFixtures.detections(c,pair=true)
        val tr=TrackingResult.Rejected(TrackingFailure.INVALID_INPUT)
        val spatial=SpatialProcessor({200}){true}.evaluate(d,tr,d.observation) as SpatialResult.Candidates
        val image=EvidenceNormalizer.image(c,d,spatial,null) as NormalizedEvidence.Batch
        fun anchor(id:String,x:Double,y:Double)=PlanarCorrespondence(PlanePoint(x,y),PlanePoint(x,y),id)
        val source=CalibrationSource("test",TableFrame("table","origin","x","y",Handedness.RIGHT_HANDED),d.observation,d.mapping,"scene",500)
        val transform=(PlanarCalibration.fit(source,listOf(anchor("a",.1,.1),anchor("b",.9,.1),anchor("c",.9,.9),anchor("d",.1,.9)),listOf(anchor("check",.4,.6))) as CalibrationFit.Valid).transform
        val supports=listOf(PlaneSupport(d.observation,"row-0-class-0",PlanePoint(.2,.25),"one",400),PlaneSupport(d.observation,"row-1-class-1",PlanePoint(.7,.6),"two",450))
        val table=EvidenceNormalizer.table(c,d,tr,TableContext(transform,"scene",SceneContinuity.VALIDATED),supports,null,{200}){true} as NormalizedEvidence.Batch
        assertNull(l.admit(token,EvidenceFixtures.normalize(c,d)+image.records+table.records,{210}){true}.rejection)
        val s=w.refresh(l,220,token); assertTrue(s.relations.isNotEmpty())
        w.invalidateGeometry(InvalidationReason.TRANSFORM_INVALID,tableOnly=true)
        val invalid=w.refresh(l,230,token)
        assertTrue(invalid.relations.filter{it.candidate.record.evidence.frame is EvidenceFrame.Table}.all{it.candidate.assessment.applicability==Applicability.INVALIDATED})
        assertTrue(invalid.relations.filter{it.candidate.record.evidence.frame is EvidenceFrame.Image}.all{it.candidate.assessment.applicability==Applicability.CURRENT})
        w.invalidateGeometry(InvalidationReason.CAMERA_MOVED)
        assertTrue(w.refresh(l,240,token).relations.all{it.candidate.assessment.applicability==Applicability.INVALIDATED})
        assertEquals(s.relations.size,l.committed(240,token).records.count{it.evidence.value is EvidenceValue.Relation})
    }

    @Test fun missingDependencySourceRejectedWithoutPartialPublication() {
        val l=EvidenceLedger(session); val w=SessionWorldModel(session)
        val b=batch("one",100); commit(l,b); val before=w.refresh(l,110,token)
        val forged=b.records.first().copy(id=b.records.first().id.copy(producerKey="bad"),
            supports=listOf(b.records.first().id.copy(producerKey="missing")))
        val view=l.committed(120,token)
        val source=object:CommittedEvidenceSource {
            override fun committed(atElapsedNs:Long,activeToken:CaptureToken?)=CommittedEvidence(session,false,
                view.records+EvidenceRecord(forged,120,100000,4,Eligibility.UNKNOWN),view.eligibility)
        }
        assertThrows(IllegalArgumentException::class.java){w.refresh(source,130,token)}
        assertEquals(before,w.snapshot())
    }

    @Test fun relationCapacityAndStalePolicyAreExplicit() {
        val l=EvidenceLedger(session); val c=EvidenceFixtures.capture(); val d=EvidenceFixtures.detections(c,pair=true)
        val tr=TrackingResult.Rejected(TrackingFailure.INVALID_INPUT)
        val spatial=SpatialProcessor({200}){true}.evaluate(d,tr,d.observation) as SpatialResult.Candidates
        val image=EvidenceNormalizer.image(c,d,spatial,null) as NormalizedEvidence.Batch
        assertNull(l.admit(token,EvidenceFixtures.normalize(c,d)+image.records,{210}){true}.rejection)
        val w=SessionWorldModel(session,current,maxRelations=1); val s=w.refresh(l,220,token)
        assertTrue(s.capacityExhausted); assertEquals(1,s.relations.size)
        assertTrue(s.assessments.values.none{it.applicability==Applicability.CURRENT})
        val stale=object:FreshnessPolicy {
            override val reference="test-only-stale"
            override fun assess(record:EvidenceRecord,atElapsedNs:Long)=Applicability.STALE
        }
        assertTrue(SessionWorldModel(session,stale).refresh(l,220,token).assessments.values.all{it.applicability==Applicability.STALE})
    }

}
