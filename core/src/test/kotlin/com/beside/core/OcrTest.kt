package com.beside.core

import com.beside.core.detection.ImageBox
import com.beside.core.ocr.*
import com.beside.core.safety.CaptureToken
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer

class OcrTest {
    private val token = CaptureToken("ocr-test", 1, 1)
    private val observation = OcrObservation("obs-1", token, 999999, "sensor", 0)
    private val objectA = OcrObjectRegion("candidate-a", "obs-1", ImageBox(0.0, 0.0, 1.0, 1.0))
    private fun request(objects: List<OcrObjectRegion> = listOf(objectA)) =
        OcrRequest("request-1", observation, 400, 200, PixelRegion(100, 40, 300, 140), 0, 100, true, objects)
    private fun line(text: String = "BOX B", box: PixelRegion? = PixelRegion(10, 10, 80, 30)) = RawOcrLine(text, box, .9f)
    private fun result(r: OcrRequest = request(), lines: List<RawOcrLine> = listOf(line())) =
        OcrCandidateMapper.map(r, lines, 1) as OcrResult.Candidates

    @Test fun recognizedTextIsNeverPhysicalIdentityAndHasProvenance() {
        val r = result(); val c = r.lines.single()
        assertEquals("BOX B", c.text)
        assertEquals(listOf("candidate-a"), c.candidateObjectIds)
        assertTrue(OcrUncertainty.IDENTITY_UNVERIFIED in c.uncertainty)
        assertTrue(OcrUncertainty.PARTIAL_LABEL_POSSIBLE in c.uncertainty)
        assertEquals(ImageBox(.275, .25, .45, .35), c.box)
        assertEquals(observation, r.request.observation)
        assertNull(r.modelVersion)
    }

    @Test fun rotatedCropBoxesMapBackToUnrotatedFullSource() {
        val box = PixelRegion(10, 20, 30, 60)
        val r = request()
        assertEquals(ImageBox(.3, .55, .4, .65), r.copy(rotationDegrees=90).sourceBox(box))
        assertEquals(ImageBox(.675, .4, .725, .6), r.copy(rotationDegrees=180).sourceBox(box))
        assertEquals(ImageBox(.6, .25, .7, .35), r.copy(rotationDegrees=270).sourceBox(box))
    }

    @Test fun duplicateLabelsRetainDistinctBoxesWithoutUniqueIdentity() {
        val r = result(lines=listOf(line(), line("BOX  B", PixelRegion(90, 20, 150, 40))))
        assertEquals(2, r.lines.size)
        assertTrue(r.lines.all { OcrUncertainty.DUPLICATE_LABEL in it.uncertainty })
        assertNotEquals(r.lines[0].box, r.lines[1].box)
    }

    @Test fun partialLabelsAreNotAutocompletedOrMatchedAsWholeLabels() {
        val r = result(lines=listOf(line("BOX")))
        assertEquals("BOX", r.lines.single().text)
        assertTrue(OcrUncertainty.PARTIAL_LABEL_POSSIBLE in r.lines.single().uncertainty)
    }

    @Test fun noTextDoesNotProveAbsentLabelOrObject() {
        val r = result(lines=listOf(line("   ")))
        assertTrue(r.lines.isEmpty())
        assertTrue(OcrUncertainty.NO_TEXT in r.uncertainty)
        assertTrue(OcrUncertainty.IDENTITY_UNVERIFIED in r.uncertainty)
    }

    @Test fun missingGeometryCannotAssociate() {
        val r = result(lines=listOf(line(box=null)))
        assertNull(r.lines.single().box)
        assertTrue(r.lines.single().candidateObjectIds.isEmpty())
        assertTrue(OcrUncertainty.MISSING_GEOMETRY in r.lines.single().uncertainty)
    }

    @Test fun ambiguousOverlappingObjectsAreAllCandidatesNotOneWinner() {
        val r = result(request(listOf(objectA,objectA.copy(candidateId="candidate-b"))))
        assertEquals(2,r.lines.single().candidateObjectIds.size)
        assertTrue(OcrUncertainty.ASSOCIATION_AMBIGUOUS in r.lines.single().uncertainty)
    }

    @Test fun labelsCrossingObjectBoundsAreNotAssignedByOverlap() {
        val r = result(request(listOf(objectA.copy(box=ImageBox(.3,.3,.4,.4)))))
        assertTrue(r.lines.single().candidateObjectIds.isEmpty())
    }

    @Test fun staleObjectGeometryAndDuplicateIdsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { request(listOf(objectA.copy(observationId="old"))) }
        assertThrows(IllegalArgumentException::class.java) { request(listOf(objectA, objectA)) }
    }

    @Test fun conflictingReadingsArePreservedAndNeverVoteToIdentity() {
        val a=result();val b=result(lines=listOf(line("BOX A")))
        assertEquals(OcrComparison.CONFLICTING_TEXT,OcrCandidateMapper.compare(a,b,"candidate-a"))
        assertEquals("BOX B",a.lines.single().text)
        assertEquals("BOX A",b.lines.single().text)
        assertEquals(OcrComparison.SAME_TEXT_UNVERIFIED,OcrCandidateMapper.compare(a,a,"candidate-a"))
        assertEquals(OcrComparison.INCOMPARABLE,OcrCandidateMapper.compare(a,b,"missing"))
        val foreign=result(request().copy(observation=observation.copy(token=token.copy(generation=2))))
        assertEquals(OcrComparison.INCOMPARABLE,OcrCandidateMapper.compare(a,foreign,"candidate-a"))
    }

    @Test fun reusedCandidateIdsAcrossCapturesAreIncomparableEvenWithSameToken() {
        val a = result()
        for (text in listOf("BOX B", "BOX A")) {
            val other = observation.copy(observationId="obs-2", captureTimestampNs=1000000)
            val b = result(request().copy(observation=other,
                objects=listOf(objectA.copy(observationId="obs-2"))), listOf(line(text)))
            assertEquals(OcrComparison.INCOMPARABLE, OcrCandidateMapper.compare(a,b,"candidate-a"))
        }
        val reusedObservationName = result(request().copy(observation=observation.copy(captureTimestampNs=1000000)))
        assertEquals(OcrComparison.INCOMPARABLE, OcrCandidateMapper.compare(a,reusedObservationName,"candidate-a"))
    }

    @Test fun malformedAndUnboundedTextOrScoresFailClosed() {
        for (raw in listOf(RawOcrLine("x",null,Float.NaN),RawOcrLine("x",null,1.1f),line("a\nsecret"),line("x".repeat(513)))) {
            assertEquals(OcrResult.Rejected(OcrFailure.INVALID_OUTPUT),OcrCandidateMapper.map(request(),listOf(raw),1))
        }
        assertEquals(OcrResult.Rejected(OcrFailure.RESOURCE_LIMIT),OcrCandidateMapper.map(request(),List(129){line()},1))
        assertEquals(OcrResult.Rejected(OcrFailure.INVALID_OUTPUT),OcrCandidateMapper.map(request(),listOf(line(box=PixelRegion(0,0,201,100))),1))
    }

    @Test fun diagnosticStringsNeverContainRecognizedText() {
        assertFalse(line("private-text").toString().contains("private-text"))
        val r=result(lines=listOf(line("private-text")))
        assertFalse(r.toString().contains("private-text"))
        assertFalse(r.lines.single().toString().contains("private-text"))
    }

    @Test fun consentRevocationAndDeadlinesFenceJobs() {
        var now=1L;var allowed=true
        val f=OcrJobFence({now},{allowed})
        assertEquals(OcrFailure.CONSENT_REQUIRED,f.begin(request().copy(localOcrConsent=false)))
        assertNull(f.begin(request()))
        assertEquals(OcrFailure.BUSY,f.begin(request().copy(requestId="two")))
        allowed=false
        assertEquals(OcrResult.Rejected(OcrFailure.CANCELLED),f.complete("request-1",listOf(line())))
        allowed=true;now=100
        assertEquals(OcrFailure.EXPIRED,f.begin(request()))
    }

    @Test fun cancelledReadersRemainBusyUntilActualCompletion() {
        val f=OcrJobFence({1},{true});assertNull(f.begin(request()))
        f.cancel("request-1");assertTrue(f.busy())
        assertEquals(OcrFailure.BUSY,f.begin(request().copy(requestId="two")))
        assertEquals(OcrResult.Rejected(OcrFailure.CANCELLED),f.complete("request-1",listOf(line())))
        assertFalse(f.busy());assertEquals(OcrFailure.DUPLICATE_REQUEST,f.begin(request()))
        assertNull(f.begin(request().copy(requestId="two")))
    }

    @Test fun foreignAndDuplicateCallbacksCannotReleaseAnotherReader() {
        val f=OcrJobFence({1},{true});assertNull(f.begin(request()))
        assertEquals(OcrResult.Rejected(OcrFailure.CANCELLED),f.complete("foreign",listOf(line())))
        assertTrue(f.busy())
        assertTrue(f.complete("request-1",listOf(line())) is OcrResult.Candidates)
        assertEquals(OcrResult.Rejected(OcrFailure.CANCELLED),f.complete("request-1",listOf(line())))
    }

    @Test fun nativeFailureCloseAndLateExpiryRemainTyped() {
        var now=1L;val f=OcrJobFence({now},{true});assertNull(f.begin(request()))
        assertEquals(OcrResult.Rejected(OcrFailure.SDK_UNAVAILABLE),f.complete("request-1",null,true))
        assertNull(f.begin(request().copy(requestId="two")));now=100
        assertEquals(OcrResult.Rejected(OcrFailure.EXPIRED),f.complete("two",listOf(line())))
        now=1;assertNull(f.begin(request().copy(requestId="three")));f.close();assertTrue(f.busy())
        assertEquals(OcrResult.Rejected(OcrFailure.CANCELLED),f.complete("three",listOf(line())))
        assertEquals(OcrFailure.CLOSED,f.begin(request()))
    }

    @Test fun roiBoundsAndWorkSizeAreFinite() {
        assertThrows(IllegalArgumentException::class.java) { request().copy(roi=PixelRegion(0,0,401,200)) }
        assertThrows(IllegalArgumentException::class.java) { request().copy(rotationDegrees=45) }
        assertThrows(IllegalArgumentException::class.java) { request().copy(deadlineElapsedNs=Long.MAX_VALUE) }
        val large=request().copy(sourceWidth=2048,sourceHeight=1024,roi=PixelRegion(0,0,2048,1024))
        assertEquals(OcrFailure.RESOURCE_LIMIT,OcrJobFence({1},{true}).begin(large))
    }

    @Test fun yuvNeutralBlackWhiteAndOddPaddedCropAreCorrect() {
        fun plane(w:Int,h:Int,stride:Int,pixel:Int,value:Int):OcrYuvPlane {
            val bytes=ByteBuffer.allocate(3+(h-1)*stride+(w-1)*pixel+1);bytes.position(3)
            for (y in 0 until h) for (x in 0 until w) bytes.put(3+y*stride+x*pixel,value.toByte())
            return OcrYuvPlane(bytes,w,h,stride,pixel)
        }
        val u=plane(3,3,8,2,128);val v=plane(3,3,8,2,128)
        val roi=PixelRegion(1,1,4,4)
        assertTrue(Yuv420Roi.extract(5,5,roi,plane(5,5,8,1,16),u,v).all { it == 0xff000000.toInt() })
        assertTrue(Yuv420Roi.extract(5,5,roi,plane(5,5,8,1,235),u,v).all { it == 0xffffffff.toInt() })
    }

    @Test fun truncatedOverlappingAndOverflowingYuvLayoutsRejectBeforeRead() {
        assertThrows(IllegalArgumentException::class.java) { OcrYuvPlane(ByteBuffer.allocate(8),3,3,3,1) }
        assertThrows(IllegalArgumentException::class.java) { OcrYuvPlane(ByteBuffer.allocate(100),3,3,2,1) }
        assertThrows(IllegalArgumentException::class.java) { OcrYuvPlane(ByteBuffer.allocate(100),3,3,Int.MAX_VALUE,Int.MAX_VALUE) }
    }

    @Test fun yuvChromaOrderProducesRedAndDoesNotChangeBufferPositions() {
        val y=ByteBuffer.wrap(byteArrayOf(0,82,82,82,82));y.position(1)
        val u=ByteBuffer.wrap(byteArrayOf(90));val v=ByteBuffer.wrap(byteArrayOf(240.toByte()))
        val pixels=Yuv420Roi.extract(2,2,PixelRegion(0,0,2,2),OcrYuvPlane(y,2,2,2,1),
            OcrYuvPlane(u,1,1,1,1),OcrYuvPlane(v,1,1,1,1))
        assertTrue(pixels.all { it == 0xffff0100.toInt() }) // Integer BT.601 rounding leaves green=1.
        assertEquals(1,y.position());assertEquals(0,u.position());assertEquals(0,v.position())
    }

    @Test fun asynchronousRequestSnapshotsObjectsAndBoundsLifetimeJobCount() {
        val objects=mutableListOf(objectA)
        val f=OcrJobFence({1},{true})
        assertNull(f.begin(request(objects)))
        objects.clear()
        val r=f.complete("request-1",listOf(line())) as OcrResult.Candidates
        assertEquals(listOf("candidate-a"),r.lines.single().candidateObjectIds)
        for (index in 1..255) {
            val id="request-${index+1}"
            assertNull(f.begin(request().copy(requestId=id)))
            f.complete(id,emptyList())
        }
        assertEquals(OcrFailure.RESOURCE_LIMIT,f.begin(request().copy(requestId="too-many")))
    }

    @Test fun deadlineCrossedDuringCandidateMappingCannotReturnSuccessfulBatch() {
        var clock=0L
        val f=OcrJobFence({clock++},{true})
        assertNull(f.begin(request().copy(deadlineElapsedNs=5)))
        assertEquals(OcrResult.Rejected(OcrFailure.EXPIRED),f.complete("request-1",listOf(line())))
    }
}
