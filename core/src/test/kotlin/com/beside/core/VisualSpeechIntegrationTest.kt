package com.beside.core

import com.beside.core.detection.DetectionResult
import com.beside.core.evidence.EvidenceNormalizer
import com.beside.core.evidence.NormalizedEvidence
import com.beside.core.goals.GoalFamily
import com.beside.core.goals.GoalStatus
import com.beside.core.ocr.*
import com.beside.core.safety.*
import com.beside.core.spatial.SpatialProcessor
import com.beside.core.spatial.SpatialResult
import com.beside.core.tracking.*
import org.junit.Assert.*
import org.junit.Test

class VisualSpeechIntegrationTest {
    private var now = 100L
    private val boundary = SessionBoundary({ now }, namespace = "visual-test", visualAssistance = true)
    private val token = requireNotNull(boundary.start().token)

    init {
        boundary.foreground(true)
        boundary.permissions(true)
        boundary.enableCamera(true)
        boundary.frameArrived(token)
        check(boundary.consentToVoice(token))
    }

    private fun say(vararg alternatives: String): VoiceTicket? {
        val turn = requireNotNull(boundary.beginRecognition(token, "fixture-speech-input"))
        return boundary.receiveTranscript(TranscriptCandidate(turn, now, alternatives.toList(), true))
    }

    private fun play(ticket: VoiceTicket) {
        assertTrue(boundary.acceptVoice(ticket))
        assertTrue(boundary.commitVoiceStart(ticket))
        assertTrue(boundary.acknowledgeVoice(ticket, VoiceDelivery.STARTED))
        assertTrue(boundary.acknowledgeVoice(ticket, VoiceDelivery.COMPLETED))
    }

    private fun scene(name: String, pair: Boolean = false, duplicate: Boolean = false) {
        val capture = EvidenceFixtures.capture(name, ++now, token)
        val detected = EvidenceFixtures.detections(capture, now + 2_000, pair)
        val candidates: DetectionResult.Candidates = if (duplicate) detected.copy(
            detections = detected.detections.map { it.copy(classIndex = 0) }) else detected
        now += 2
        val first = candidates.detections.first()
        val track = TrackCandidateState(TrackId(token, 1, "visual-fixture"), TrackLifecycle.TENTATIVE,
            TrackVisibility.VISIBLE, first.box, null, capture.captureNs,
            listOf(ObservationLink(name, TrackingInputs.candidateId(first))),
            setOf(TrackUncertainty.CAMERA_CONTINUITY_UNKNOWN))
        val tracks = TrackingResult.Candidates(candidates.observation, listOf(track), emptyList(), "fixture")
        val spatial = SpatialProcessor({ now }) { true }.evaluate(candidates, tracks, candidates.observation)
            as SpatialResult.Candidates
        val records = EvidenceFixtures.normalize(capture, candidates) +
            (EvidenceNormalizer.tracking(capture, candidates, tracks, null) as NormalizedEvidence.Batch).records +
            (EvidenceNormalizer.image(capture, candidates, spatial, null) as NormalizedEvidence.Batch).records
        assertNull(boundary.admitEvidence(token, NormalizedEvidence.Batch(capture, records)) { true }.rejection)
        boundary.noteVisualFrame(capture, 0, candidates.observation.deadlineNs)
    }

    private fun read(id: String, text: String, flags: Set<OcrUncertainty> = emptySet()) {
        val capture = EvidenceFixtures.capture("ocr-${++now}", now, token)
        val request = OcrRequest(id, OcrObservation(capture.observationId, token, capture.captureNs,
            capture.captureClockDomain, capture.receivedElapsedNs), 80, 80, PixelRegion(20, 20, 60, 60),
            0, now + 2_000, true)
        val result = OcrResult.Candidates(request, ++now,
            listOf(OcrTextCandidate(text, EvidenceFixtures.box, null, emptyList(), flags)), emptySet())
        assertNull(boundary.admitEvidence(token, EvidenceNormalizer.ocr(capture, result, null)) { true }.rejection)
    }

    private fun pending() = requireNotNull(boundary.pendingVisualRequest(token))

    @Test fun paraphrasesWaitForNewSceneAndFollowUpUsesLatestView() {
        scene("before")
        now++
        assertNull(say("What can you see?", "What is in front of me?"))
        val request = pending()
        assertTrue(boundary.needsVisualDetection(token))
        assertNull(boundary.pollVisualRequest(request))
        scene("fresh")
        assertFalse(boundary.needsVisualDetection(token))
        val output = requireNotNull(boundary.pollVisualRequest(request))
        assertTrue(output.speech.contains("cup"))
        play(output)
        assertNull(say("Where is it?"))
        val followUp = pending()
        scene("follow-up", pair = true)
        assertTrue(requireNotNull(boundary.pollVisualRequest(followUp)).speech.contains("left side"))
    }

    @Test fun ambiguousObjectsAndReversedSpatialPairsAreHandled() {
        assertNull(say("Where is my cup?"))
        val request = pending()
        scene("duplicates", pair = true, duplicate = true)
        play(requireNotNull(boundary.pollVisualRequest(request)).also {
            assertTrue(it.speech.contains("several possible matches"))
        })
        assertNull(say("Is the bottle to the right of the cup?"))
        val relative = pending()
        scene("pair", pair = true)
        assertTrue(requireNotNull(boundary.pollVisualRequest(relative)).speech.contains("bottle is to the right of"))
    }

    @Test fun ocrReadsOnlyTheRequestedObservationAndFencesInterruptedResult() {
        assertNull(say("Can you read this for me?"))
        val request = pending()
        assertTrue(request.needsText)
        read("diagnostic", "OTHER TEXT")
        assertNull(boundary.pollVisualRequest(request))
        read(request.id, "LABEL A")
        val ticket = requireNotNull(boundary.pollVisualRequest(request))
        assertEquals("The camera read: LABEL A", ticket.speech)
        play(ticket)
        assertEquals(ticket.speech, say("I didn't understand.")?.speech)
        boundary.interruptVoice()
        assertNull(say("What does this label say?"))
        val interrupted = pending()
        boundary.interruptVoice()
        read(interrupted.id, "LATE TEXT")
        assertNull(boundary.pollVisualRequest(interrupted))
    }

    @Test fun staleOrMissingEvidenceCannotBecomeAnAnswer() {
        assertNull(say("Describe the surroundings."))
        val request = pending()
        now = request.deadlineNs
        play(requireNotNull(boundary.pollVisualRequest(request)).also {
            assertEquals(VoiceFeedback.NO_VISUAL_EVIDENCE, it.message)
        })
        assertNull(say("Where is the cup?"))
        val next = pending()
        scene("expires")
        val output = requireNotNull(boundary.pollVisualRequest(next))
        assertTrue(boundary.acceptVoice(output))
        now = output.startByNs
        assertFalse(boundary.commitVoiceStart(output))
    }

    @Test fun naturalTaskRequestsNeverTreatABoxOrAcknowledgmentAsVerification() {
        val packing = requireNotNull(say("Could you help me pack these items?"))
        assertEquals(GoalFamily.PACK_A, boundary.goalDiagnostics()?.requirements?.family)
        play(packing)
        play(requireNotNull(say("Can you help me organize these things?")).also {
            assertTrue(it.speech.contains("packing or sorting"))
        })
        play(requireNotNull(say("Sorting")))
        play(requireNotNull(say("Help me sort these objects.")))
        assertEquals(GoalFamily.SORT_B, boundary.goalDiagnostics()?.requirements?.family)
        assertEquals(GoalStatus.AWAITING_CLARIFICATION, boundary.goalDiagnostics()?.status)
        play(requireNotNull(say("What should I do next?")))
        assertTrue(requireNotNull(say("Did I put it in the right box?")).speech.contains("can't verify"))
        assertNull(boundary.taskDiagnostics()?.task)
        assertNull(boundary.verificationDiagnostics())
    }

    @Test fun conflictingRecognitionAndCriticalControlsFailClosed() {
        assertEquals(VoiceFeedback.ASK_AGAIN, say("Read this", "Stop")?.message)
        boundary.interruptVoice()
        assertEquals(VoiceFeedback.ASK_AGAIN, say("Don't stop for a moment")?.message)
        boundary.interruptVoice()
        assertNull(say("Stop for a moment."))
        assertEquals(CaptureState.PAUSED, boundary.snapshot().state)
        assertNull(boundary.pendingVisualRequest(token))
    }
}
