package com.beside.core

import com.beside.core.detection.*
import com.beside.core.ocr.*
import com.beside.core.safety.CaptureToken
import com.beside.core.tracking.*
import org.junit.Assert.*
import org.junit.Test

class HandsetIntegrationTest {
    private val token = CaptureToken("integration", 1, 2)
    private val artifact = DetectorArtifact("synthetic", "a".repeat(64), "fixture",
        DetectorEncoding.YOLOX_GRID, 32, 2)
    private val detectorPolicy = DetectionPolicy(.1f, .5f, 32, 8)
    private val mapping = DetectionImageMapping(80, 60, 32, true)
    private var now = 10L
    private var admitted = true
    private val adapter = CandidateDetectorAdapter(artifact, detectorPolicy, { now }, { admitted && it == token })
    private val tracker = SessionCandidateTracker(token, TrackingPolicy(.1f, .35f, .5, 0.0, .05, 2,
        600_000_000L, 2_000_000_000L, 1_000_000_000L, 16, 8, 20), { now }, { admitted && it == token })

    private fun frame(sequence: Int) = DetectionObservation("observation-$sequence", token, 1, 1_000,
        sequence * 100_000_000L, "test-camera")

    private fun output(delta: Float = 0f) = FloatArray(artifact.rows * artifact.columns).also {
        for ((row, x, klass) in listOf(0 to 1f, 1 to 3f).mapIndexed { index, (row, x) -> Triple(row, x, index) }) {
            val off = row * artifact.columns
            it[off] = x + delta - row
            it[off+1] = 1.25f
            it[off+4] = .9f
            it[off+5+klass] = .9f
        }
    }

    private fun batch(sequence: Int, delta: Float = 0f): DetectionResult.Candidates =
        adapter.detect(FloatArray(3 * 32 * 32), frame(sequence), mapping) { output(delta) } as DetectionResult.Candidates

    private fun labels(batch: DetectionResult.Candidates, vararg texts: String): OcrResult.Candidates {
        val obs = batch.observation
        val region = batch.detections.first().box
        val id = TrackingInputs.candidateId(batch.detections.first())
        val request = OcrRequest("ocr-${obs.observationId}-${texts.first()}", OcrObservation(obs.observationId,
            token, obs.captureTimestampNs, obs.captureClockDomainId, obs.receivedElapsedNs), 80, 60,
            PixelRegion(0, 0, 80, 60), 0, 900, true)
        return OcrResult.Candidates(request, now, texts.map { OcrTextCandidate(it, region, .9f, listOf(id), emptySet()) }, emptySet())
    }

    @Test fun tensorUsesBgrPlanesAndRotationWhileGeometryReturnsToFullSource() {
        val rotated = DetectionImageMapping(8, 8, 32, true, 2, 1, 2, 4, 90)
        val pixels = intArrayOf(0x112233, 0x445566, 0x112233, 0x445566, 0x112233, 0x445566, 0x112233, 0x445566)
        val tensor = DetectorTensor.build(pixels, rotated) { true }!!
        assertEquals(51f, tensor[0], 0f)
        assertEquals(34f, tensor[1024], 0f)
        assertEquals(17f, tensor[2048], 0f)
        assertEquals(114f, tensor[31 * 32], 0f)
        assertEquals(ImageBox(.25, .375, .375, .625), rotated.sourceBox(0.0, 0.0, 16.0, 8.0))
        assertNull(DetectorTensor.build(pixels, rotated) { false })
        val warp = DetectionImageMapping(8, 8, 32, false, 2, 1, 2, 4, 90)
        val nano = DetectorTensor.build(pixels, warp) { true }!!
        assertEquals((51f-103.53f)/57.375f, nano[0], .00001f)
    }

    @Test fun exactOcrJoinsWhileLateTextCannotRewriteNewerTracks() {
        val first = batch(1)
        val update = tracker.update(TrackingInputs.fromDetection(first)) as TrackingResult.Candidates
        assertEquals(2, update.tracks.size)
        assertTrue(tracker.annotateCurrent(first, labels(first, "BOX A")))
        val second = batch(2, .1f)
        val moved = tracker.update(TrackingInputs.fromDetection(second).copy(cameraContinuityUnknown = true)) as TrackingResult.Candidates
        assertEquals(update.tracks.map { it.id }, moved.tracks.map { it.id })
        assertTrue(moved.tracks.all { it.predictedBox == null && TrackUncertainty.CAMERA_CONTINUITY_UNKNOWN in it.uncertainty })
        assertFalse(tracker.annotateCurrent(first, labels(first, "BOX B")))
        assertTrue(tracker.annotateCurrent(second, labels(second, "BOX B")))
        val third = tracker.update(TrackingInputs.fromDetection(batch(3, .2f))) as TrackingResult.Candidates
        assertTrue(third.tracks.any { it.lifecycle == TrackLifecycle.LOST && TrackUncertainty.CONFLICTING_LABEL in it.uncertainty })
        assertEquals(TrackingResult.Rejected(TrackingFailure.STALE), tracker.update(TrackingInputs.fromDetection(second)))
    }

    @Test fun invalidatedCameraPredictionsStayUnavailableAfterLaterFrames() {
        val first = tracker.update(TrackingInputs.fromDetection(batch(1))) as TrackingResult.Candidates
        tracker.update(TrackingInputs.fromDetection(batch(2), cameraMoved = true))
        val later = tracker.update(TrackingInputs.fromDetection(batch(3))) as TrackingResult.Candidates
        assertTrue(later.tracks.filter { it.id in first.tracks.map { old -> old.id } }.all {
            it.predictedBox == null && it.visibility == TrackVisibility.UNKNOWN
        })
    }

    @Test fun nativeReturnAfterRevocationOrDeadlineCannotPublish() {
        val tensor = FloatArray(3 * 32 * 32)
        assertEquals(DetectionResult.Rejected(DetectionFailure.CANCELLED),
            adapter.detect(tensor, frame(1), mapping) { admitted = false; output() })
        admitted = true
        assertEquals(DetectionResult.Rejected(DetectionFailure.EXPIRED),
            adapter.detect(tensor, frame(2), mapping) { now = 1_000; output() })
    }
}
