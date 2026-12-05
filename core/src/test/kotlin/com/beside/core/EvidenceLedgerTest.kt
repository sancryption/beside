package com.beside.core

import com.beside.core.detection.*
import com.beside.core.evidence.*
import com.beside.core.ocr.*
import com.beside.core.quality.CaptureQualityEvaluator
import com.beside.core.quality.QualityFinding
import com.beside.core.safety.*
import com.beside.core.spatial.*
import com.beside.core.tracking.*
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

internal object EvidenceFixtures {
    val token = CaptureToken("evidence-test", 1, 1)
    private val model = DetectorArtifact("test-model", "a".repeat(64), "synthetic", DetectorEncoding.YOLOX_GRID, 32, 2)
    private val policy = DetectionPolicy(.1f, .5f, 16, 16)
    private val mapping = DetectionImageMapping(80, 80, 32, false)
    val box = ImageBox(.15, .2, .25, .3)
    val second = ImageBox(.65, .55, .75, .65)
    val quality = EvidenceNormalizer.quality(CaptureQualityEvaluator().unavailable(QualityFinding.INVALID_LUMA))

    fun capture(id: String = "first", tick: Long = 100, token: CaptureToken = this.token) =
        EvidenceCapture(token, id, tick - 20, "fixture-camera", tick, Instant.EPOCH)

    fun detections(capture: EvidenceCapture, deadline: Long = 1_000, pair: Boolean = false): DetectionResult.Candidates {
        val o = DetectionObservation(capture.observationId, capture.token, capture.receivedElapsedNs, deadline,
            capture.captureNs, capture.captureClockDomain)
        val candidates = listOf(DetectionCandidate(0, .65f, box, 0)) +
            if (pair) listOf(DetectionCandidate(1, .51f, second, 1)) else emptyList()
        return DetectionResult.Candidates(o, model, policy, mapping, capture.receivedElapsedNs + 1, candidates, 0, 0)
    }

    fun normalize(capture: EvidenceCapture, batch: DetectionResult.Candidates = detections(capture)) =
        (EvidenceNormalizer.detector(capture, batch, quality) { listOf("cup", "bottle").getOrNull(it) }
            as NormalizedEvidence.Batch).records
}

class EvidenceLedgerTest {
    private val token = EvidenceFixtures.token
    private val capture = EvidenceFixtures.capture()
    private val records = EvidenceFixtures.normalize(capture)
    private val ledger = EvidenceLedger(EvidenceSession(token), 16)
    private fun admit(drafts: List<EvidenceDraft> = records, time: Long = 200) =
        ledger.admit(token, drafts, { time }) { true }

    @Test fun exactProvenanceTypedValuesAndImmutableSnapshots() {
        assertEquals(2, admit().inserted)
        val classRecord = ledger[records.first().id]!!
        assertEquals(EvidenceValue.Text("cup"), classRecord.evidence.value)
        assertEquals(capture, classRecord.evidence.capture)
        assertEquals(200L, classRecord.admittedElapsedNs)
        assertEquals(Eligibility.UNKNOWN, classRecord.freshnessAtAdmission)
        assertEquals(ScoreScale.YOLOX_OBJECTNESS_TIMES_CLASS, classRecord.evidence.rawScore!!.scale)
        assertEquals(listOf(QualityFinding.INVALID_LUMA), classRecord.evidence.observationQuality!!.findings)
        assertEquals(EvidenceContext(), classRecord.evidence.context)
        val links = mutableListOf(classRecord.evidence.id)
        val affirmation = classRecord.evidence.copy(id = classRecord.evidence.id.copy(producerKey = "repeat"), supports = links)
        assertEquals(1, admit(listOf(affirmation)).inserted)
        links.clear()
        val snapshot = ledger[affirmation.id]!!
        assertEquals(listOf(classRecord.evidence.id), snapshot.evidence.supports)
        assertThrows(UnsupportedOperationException::class.java) {
            (snapshot.evidence.supports as MutableList).clear()
        }
        assertThrows(UnsupportedOperationException::class.java) {
            (ledger.observation(capture.observationId) as MutableList).clear()
        }
        assertEquals(listOf(classRecord, snapshot), ledger.subject(classRecord.evidence.subject, EvidencePredicate.CLASS))
    }

    @Test fun rejectsUnsupportedInvalidDuplicateAndForeignRecords() {
        assertEquals(2, admit().inserted)
        assertEquals(2, admit().duplicates)
        val draft = records.first()
        val cases = listOf(
            draft.copy(value = EvidenceValue.Text("bottle")) to EvidenceRejection.CONFLICTING_ID,
            draft.copy(schemaVersion = "1.0.0") to EvidenceRejection.UNSUPPORTED_VERSION,
            draft.copy(epistemicStatus = EpistemicStatus.UNKNOWN) to EvidenceRejection.INVALID_RECORD,
            draft.copy(id = draft.id.copy(predicate = EvidencePredicate.VISIBLE)) to EvidenceRejection.INVALID_RECORD,
            draft.copy(capture = capture.copy(captureNs = 77)) to EvidenceRejection.INVALID_CONTEXT,
            draft.copy(context = EvidenceContext(goal = RevisionRef("unsupported", 1))) to EvidenceRejection.INVALID_CONTEXT,
        )
        for ((modified, reason) in cases) assertEquals(reason, admit(listOf(modified)).rejection)
        val foreign = token.copy(session = 2)
        assertEquals(EvidenceRejection.FOREIGN_SESSION, ledger.admit(foreign, records, { 200 }) { true }.rejection)
        assertEquals(2, ledger.diagnostics().size)
    }

    @Test fun dependencyValidationAndContradictionPreserveHistory() {
        val original = records.first()
        val missing = original.id.copy(producerKey = "missing")
        val derived = original.copy(id = original.id.copy(producerKey = "derived"))
        assertEquals(EvidenceRejection.MISSING_REFERENCE, admit(listOf(derived.copy(supports = listOf(missing)))).rejection)
        assertEquals(EvidenceRejection.FUTURE_OR_CYCLIC_REFERENCE,
            admit(listOf(derived.copy(supports = listOf(derived.id)))).rejection)
        val cyclic = original.copy(supports = listOf(derived.id))
        assertEquals(EvidenceRejection.MISSING_REFERENCE,
            admit(listOf(cyclic, derived.copy(supports = listOf(original.id)))).rejection)
        assertEquals(0, ledger.diagnostics().size)
        assertEquals(2, admit().inserted)
        assertEquals(EvidenceRejection.DUPLICATE_REFERENCE,
            admit(listOf(derived.copy(supports = listOf(original.id, original.id)))).rejection)
        val foreign = original.id.copy(token = token.copy(session = 2))
        assertEquals(EvidenceRejection.FOREIGN_SESSION, admit(listOf(derived.copy(supports = listOf(foreign)))).rejection)
        val conflict = derived.copy(value = EvidenceValue.Text("bottle"), contradicts = listOf(original.id))
        assertEquals(1, admit(listOf(conflict)).inserted)
        assertEquals(EvidenceValue.Text("cup"), ledger[original.id]!!.evidence.value)
        assertEquals(listOf(original.id), ledger[conflict.id]!!.evidence.contradicts)
        assertTrue(ledger[original.id]!!.evidence.contradicts.isEmpty())
        val unsupported = derived.copy(id = derived.id.copy(producerKey = "other"), contradicts = listOf(records[1].id))
        assertEquals(EvidenceRejection.INCOMPATIBLE_REFERENCE, admit(listOf(unsupported)).rejection)
    }

    @Test fun captureOrderExpiryAndReplayUseDifferentClocks() {
        val later = EvidenceFixtures.normalize(EvidenceFixtures.capture("later", 150))
        assertEquals(2, admit(later).inserted)
        assertEquals(2, admit(time = 300).inserted)
        val secondLedger = EvidenceLedger(EvidenceSession(token), 16)
        secondLedger.admit(token, later, { 200 }) { true }
        secondLedger.admit(token, records, { 300 }) { true }
        val old = ledger[records.first().id]!!
        assertEquals(secondLedger[old.evidence.id], old)
        assertEquals(3L, old.commitSequence)
        assertTrue(old.evidence.capture.captureNs < later.first().capture.captureNs)
        val forward = old.evidence.copy(id = old.evidence.id.copy(producerKey = "forward"), supports = listOf(later.first().id))
        assertEquals(EvidenceRejection.FUTURE_OR_CYCLIC_REFERENCE, admit(listOf(forward)).rejection)
        assertEquals(Eligibility.UNKNOWN, ledger.eligibility(old.evidence.id, 999, token))
        assertEquals(Eligibility.EXPIRED, ledger.eligibility(old.evidence.id, 1_000, token))
        assertEquals(EvidenceRejection.EXPIRED, admit(time = 1_000).rejection)
        assertEquals(old, ledger[old.evidence.id])
    }

    @Test fun onlyQualifiedSpatialAndTrackCandidatesUseSupportingBoxes() {
        val detector = EvidenceFixtures.detections(capture, pair = true)
        val observation = detector.observation
        val subjectId = TrackingInputs.candidateId(detector.detections[0])
        val link = ObservationLink(capture.observationId, subjectId)
        val track = TrackCandidateState(TrackId(token, 1, "tracker"), TrackLifecycle.TENTATIVE, TrackVisibility.VISIBLE,
            EvidenceFixtures.box, null, capture.captureNs, listOf(link), setOf(TrackUncertainty.CAMERA_MOVED))
        val lost = TrackCandidateState(TrackId(token, 2, "tracker"), TrackLifecycle.LOST, TrackVisibility.NOT_VISIBLE,
            EvidenceFixtures.box, null, capture.captureNs, listOf(link), emptySet())
        val tracks = TrackingResult.Candidates(observation, listOf(track, lost), emptyList(), "fixture-tracker")
        val tracker = EvidenceNormalizer.tracking(capture, detector, tracks, null) as NormalizedEvidence.Batch
        assertEquals(2, tracker.records.size)
        val visibility = tracker.records.first { it.id.predicate == EvidencePredicate.VISIBLE }
        assertTrue(TrackUncertainty.CAMERA_MOVED in (visibility.detail as EvidenceDetail.Tracking).uncertainty)
        assertEquals(EvidenceRejection.MISSING_REFERENCE, admit(tracker.records).rejection)

        val spatial = SpatialProcessor({ 200 }) { true }.evaluate(detector, tracks, observation) as SpatialResult.Candidates
        assertEquals(TableAvailability.UNAVAILABLE, spatial.tableAvailability)
        val image = EvidenceNormalizer.image(capture, detector, spatial, null) as NormalizedEvidence.Batch
        val left = image.records.first { it.value is EvidenceValue.Relation && it.value.kind == RelationKind.LEFT_OF }
        assertEquals(2, left.supports.size)
        assertEquals(4, admit(EvidenceFixtures.normalize(capture, detector)).inserted)
        assertEquals(2, admit(tracker.records).inserted)
        assertEquals(image.records.size, admit(image.records).inserted)
        val saved = ledger[left.id]
        assertEquals(Eligibility.INVALIDATED, ledger.eligibility(left.id, 201, token, cameraMovedSinceCapture = true))
        assertEquals(Eligibility.INVALIDATED, ledger.eligibility(visibility.id, 201, token, cameraMovedSinceCapture = true))
        assertTrue(ledger.invalidate(left.supports.first()))
        assertEquals(Eligibility.INVALIDATED, ledger.eligibility(left.id, 201, token))
        assertEquals(saved, ledger[left.id])
    }

    @Test fun delayedDerivationCanRetainHistoricalSupportWithoutExtendingIt() {
        val parent = records.first().copy(expiresElapsedNs = 250)
        assertEquals(1, admit(listOf(parent)).inserted)
        val later = parent.copy(id = parent.id.copy(producerKey = "derived"), expiresElapsedNs = 900,
            supports = listOf(parent.id))
        assertEquals(1, admit(listOf(later), time = 300).inserted)
        val record = ledger[later.id]!!
        assertEquals(250L, record.expiresElapsedNs)
        assertEquals(Eligibility.EXPIRED, record.freshnessAtAdmission)
        assertEquals(300L, record.admittedElapsedNs)
        assertEquals(EvidenceValue.Text("cup"), record.evidence.value)
    }

    @Test fun tableRequiresIndependentSupportAndApplicableCalibration() {
        val batch = EvidenceFixtures.detections(capture, pair = true)
        val o = batch.observation
        fun anchor(id: String, x: Double, y: Double) = PlanarCorrespondence(PlanePoint(x, y), PlanePoint(x, y), id)
        val source = CalibrationSource("fixture", TableFrame("table", "corner", "x", "y", Handedness.RIGHT_HANDED),
            o, batch.mapping, "fixture-scene", 500)
        val anchors = listOf(anchor("a", .1, .1), anchor("b", .9, .1), anchor("c", .9, .9), anchor("d", .1, .9))
        val calibration = (PlanarCalibration.fit(source, anchors, listOf(anchor("check", .4, .6))) as CalibrationFit.Valid)
            .transform
        val valid = TableContext(calibration, "fixture-scene", SceneContinuity.VALIDATED)
        val contacts = listOf(PlaneSupport(o, "row-0-class-0", PlanePoint(.2, .25), "contact-1", 400),
            PlaneSupport(o, "row-1-class-1", PlanePoint(.7, .6), "contact-2", 450))
        fun run(context: TableContext, points: List<PlaneSupport>, time: Long = 200) =
            (EvidenceNormalizer.table(capture, batch, TrackingResult.Rejected(TrackingFailure.INVALID_INPUT),
                context, points, null, { time }) { true } as NormalizedEvidence.Batch).records
        val table = run(valid, contacts)
        assertEquals(2, table.size)
        assertTrue(table.all { it.frame is EvidenceFrame.Table && it.expiresElapsedNs == 400L })
        assertEquals(listOf("contact-1", "contact-2"), (table.first().detail as EvidenceDetail.Geometry).planeSupportIds)
        assertTrue(run(valid, contacts.drop(1)).isEmpty())
        assertTrue(run(valid, listOf(contacts.first().copy(supportId = "check"), contacts.last())).isEmpty())
        assertTrue(run(valid, contacts, 400).isEmpty())
        assertTrue(run(valid.copy(continuity = SceneContinuity.CAMERA_MOVED), contacts).isEmpty())
        assertEquals(4, admit(EvidenceFixtures.normalize(capture, batch)).inserted)
        assertEquals(2, admit(table).inserted)
    }

    @Test fun ocrRetainsAmbiguityAndUnknownNull() {
        val request = OcrRequest("request-1", OcrObservation(capture.observationId, token, capture.captureNs,
            capture.captureClockDomain, capture.receivedElapsedNs), 80, 80, PixelRegion(0, 0, 80, 80), 0, 700, true,
            listOf(OcrObjectRegion("left", capture.observationId, EvidenceFixtures.box),
                OcrObjectRegion("right", capture.observationId, EvidenceFixtures.second)))
        val line = OcrTextCandidate("A", null, null, listOf("left", "right"), setOf(OcrUncertainty.ASSOCIATION_AMBIGUOUS))
        val inferred = EvidenceNormalizer.ocr(capture, OcrResult.Candidates(request, 110, listOf(line), emptySet()), null)
            as NormalizedEvidence.Batch
        assertEquals(1, admit(inferred.records).inserted)
        val e = inferred.records.single()
        assertEquals(SubjectKind.OCR_LINE, e.subject.kind)
        val detail = e.detail as EvidenceDetail.TextRegion
        assertEquals(2, detail.candidateObjects.size)
        assertTrue(OcrUncertainty.IDENTITY_UNVERIFIED in detail.uncertainty)
        val noText = EvidenceNormalizer.ocr(capture, OcrResult.Candidates(request, 111, emptyList(), emptySet()), null)
            as NormalizedEvidence.Batch
        assertNull(noText.records.single().value)
        assertEquals(EpistemicStatus.UNKNOWN, noText.records.single().epistemicStatus)
        assertEquals(1, admit(noText.records).inserted)
        assertTrue(EvidenceNormalizer.ocr(capture.copy(captureNs = 10),
            OcrResult.Candidates(request, 110, listOf(line), emptySet()), null) is NormalizedEvidence.Rejected)
    }

    @Test fun capacityAndCancellationKeepBatchesAtomicAndDeletionClearsIndexes() {
        val small = EvidenceLedger(EvidenceSession(token), 1)
        assertEquals(EvidenceRejection.CAPACITY, small.admit(token, records, { 200 }) { true }.rejection)
        assertEquals(0, small.diagnostics().size)
        var checks = 0
        assertEquals(EvidenceRejection.CANCELLED, ledger.admit(token, records, { 200 }) { ++checks == 1 }.rejection)
        assertEquals(0, ledger.diagnostics().size)
        assertEquals(EvidenceRejection.EXPIRED, ledger.admit(token, records, { if (checks++ == 2) 200 else 1_000 })
            { true }.rejection)
        assertEquals(2, admit().inserted)
        ledger.delete()
        assertNull(ledger[records.first().id])
        assertTrue(ledger.observation(capture.observationId).isEmpty())
        assertTrue(ledger.subject(records.first().subject, EvidencePredicate.CLASS).isEmpty())
        assertTrue(ledger.diagnostics().recent.isEmpty())
        assertTrue(ledger.diagnostics().rejected.isEmpty())
        assertEquals(EvidenceRejection.DELETED, admit().rejection)
    }

    @Test fun fullProducerOcrBatchFitsTheEvidenceAdapter() {
        val request = OcrRequest("full-request", OcrObservation(capture.observationId, token, capture.captureNs,
            capture.captureClockDomain, capture.receivedElapsedNs), 80, 80, PixelRegion(0, 0, 80, 80), 0, 700, true)
        val raw = List(OcrCandidateMapper.MAX_LINES) { RawOcrLine("line-$it", null, null) }
        val mapped = OcrCandidateMapper.map(request, raw, 110) as OcrResult.Candidates
        val normalized = EvidenceNormalizer.ocr(capture, mapped, null) as NormalizedEvidence.Batch
        val adequate = EvidenceLedger(EvidenceSession(token), OcrCandidateMapper.MAX_LINES)
        assertEquals(128, adequate.admit(token, normalized.records, { 200 }) { true }.inserted)
        assertEquals(128, adequate.observation(capture.observationId).size)
    }

    @Test fun sessionBoundaryFencesRevocationStopAndSupersededCaptures() {
        val boundary = SessionBoundary({ 200 })
        boundary.foreground(true)
        boundary.start()
        boundary.permissions(true)
        val first = boundary.enableCamera(true).token!!
        val frame = EvidenceFixtures.capture(token = first)
        val result = NormalizedEvidence.Batch(frame, EvidenceFixtures.normalize(frame))
        assertEquals(2, boundary.admitEvidence(first, result) { true }.inserted)
        boundary.permissions(false)
        assertEquals(EvidenceRejection.CANCELLED, boundary.admitEvidence(first, result) { true }.rejection)
        assertEquals(2, boundary.evidenceDiagnostics()!!.size)
        boundary.resume()
        boundary.permissions(true)
        val second = boundary.enableCamera(true).token!!
        assertNotEquals(first, second)
        assertEquals(EvidenceRejection.CANCELLED, boundary.admitEvidence(first, result) { true }.rejection)
        boundary.stop()
        assertEquals(EvidenceRejection.DELETED, boundary.admitEvidence(first, result) { true }.rejection)
        assertNull(boundary.evidenceDiagnostics())
        boundary.start()
        boundary.enableCamera(true)
        assertEquals(EvidenceRejection.FOREIGN_SESSION, boundary.admitEvidence(first, result) { true }.rejection)
        assertEquals(0, boundary.evidenceDiagnostics()!!.size)
    }

    @Test fun deletionFencesPendingCallbackOnAnotherThread() {
        val boundary = SessionBoundary({ 200 })
        boundary.foreground(true)
        boundary.start()
        boundary.permissions(true)
        val first = boundary.enableCamera(true).token!!
        val ready = CountDownLatch(1)
        val release = CountDownLatch(1)
        val rejection = AtomicReference<EvidenceRejection>()
        val producer = thread(isDaemon = true) {
            val frame = EvidenceFixtures.capture(token = first)
            val normalized = NormalizedEvidence.Batch(frame, EvidenceFixtures.normalize(frame))
            ready.countDown()
            if (release.await(3, TimeUnit.SECONDS)) {
                rejection.set(boundary.admitEvidence(first, normalized) { true }.rejection)
            }
        }
        try {
            assertTrue(ready.await(3, TimeUnit.SECONDS))
            boundary.stop()
        } finally {
            release.countDown()
        }
        producer.join(3_000)
        assertEquals(EvidenceRejection.DELETED, rejection.get())
        assertTrue(boundary.evidenceForObservation("first").isEmpty())
    }
}
