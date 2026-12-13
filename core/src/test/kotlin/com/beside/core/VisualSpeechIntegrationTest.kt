package com.beside.core

import com.beside.core.detection.DetectionResult
import com.beside.core.detection.ImageBox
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

    private fun scene(name: String, pair: Boolean = false, duplicate: Boolean = false, overlap: Boolean = false,
        firstLabel: String? = null, nearby: Boolean = false) {
        val capture = EvidenceFixtures.capture(name, ++now, token)
        val detected = EvidenceFixtures.detections(capture, now + 2_000, pair)
        val candidates: DetectionResult.Candidates = if (duplicate) detected.copy(
            detections = detected.detections.mapIndexed { index, candidate ->
                candidate.copy(classIndex = 0, box = if (overlap && index == 1) ImageBox(.22, .2, .35, .3)
                    else candidate.box)
            }) else if (nearby) detected.copy(
                detections = detected.detections.mapIndexed { index, candidate ->
                    if (index == 0) candidate.copy(box = ImageBox(.10, .2, .18, .3))
                    else candidate.copy(box = ImageBox(.19, .2, .27, .3))
                }) else detected
        now += 2
        val first = candidates.detections.first()
        val track = TrackCandidateState(TrackId(token, 1, "visual-fixture"), TrackLifecycle.TENTATIVE,
            TrackVisibility.VISIBLE, first.box, null, capture.captureNs,
            listOf(ObservationLink(name, TrackingInputs.candidateId(first))),
            setOf(TrackUncertainty.CAMERA_CONTINUITY_UNKNOWN))
        val tracks = TrackingResult.Candidates(candidates.observation, listOf(track), emptyList(), "fixture")
        val spatial = SpatialProcessor({ now }) { true }.evaluate(candidates, tracks, candidates.observation)
            as SpatialResult.Candidates
        val detector = if (firstLabel == null) EvidenceFixtures.normalize(capture, candidates) else
            (EvidenceNormalizer.detector(capture, candidates, null) {
                when (it) { 0 -> firstLabel; 1 -> "bottle"; else -> null }
            }
                as NormalizedEvidence.Batch).records
        val records = detector +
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

    @Test fun expandedObjectSearchResolvesAnAliasAndKeepsItsContext() {
        assertNull(say("Find my tea towel.", "Where is the dish towel?"))
        val request = pending()
        assertEquals("dish towel", request.searchLabel)
        scene("dish-towel", firstLabel = "dish towel")
        play(requireNotNull(boundary.pollVisualRequest(request)).also {
            assertTrue(it.speech.contains("possible dish towel"))
        })
        now++
        assertNull(say("Can you see it now?"))
        val retry = pending()
        assertEquals("dish towel", retry.searchLabel)
        assertNull(boundary.pollVisualRequest(retry))
        scene("new-dish-towel", firstLabel = "dish towel")
        assertTrue(requireNotNull(boundary.pollVisualRequest(retry)).speech.contains("possible dish towel"))
    }

    @Test fun paraphrasesWaitForNewSceneAndFollowUpUsesLatestView() {
        scene("before")
        now++
        assertNull(say("What's in front of me?", "Whats infront of me?", "What can you see?"))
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

    @Test fun namedSearchDistinguishesVocabularyFromAVisualMiss() {
        boundary.noteVisualVocabulary(token, setOf("bottle", "headphones"))
        val unsupported = requireNotNull(say("Do you see my wallet?"))
        assertTrue(unsupported.speech.contains("does not have a label for wallet"))
        assertFalse(boundary.needsVisualDetection(token))
        play(unsupported)

        now++
        assertNull(say("Do you see my headphone?", "Hey Beside do you see my head fauns?", "Do you see my head phones?"))
        val search = pending()
        assertEquals("headphones", search.searchLabel)
        scene("headphones-absent", firstLabel = "bottle")
        assertTrue(requireNotNull(boundary.pollVisualRequest(search)).speech.contains("couldn't identify"))
    }

    @Test fun genericFanSearchUsesSubtypesAndReportsTheClassSupportedByEvidence() {
        boundary.noteVisualVocabulary(token, listOf("fan", "ceiling fan", "table fan", "lamp"))
        assertNull(say("Find the electric fan"))
        val search = pending()
        assertEquals("fan", search.searchLabel)
        assertTrue(search.matchesSearchLabel("ceiling fan"))
        assertFalse(search.matchesSearchLabel("lamp"))
        scene("ceiling-fan", firstLabel = "ceiling fan")
        val output = requireNotNull(boundary.pollVisualRequest(search))
        assertTrue(output.speech.contains("possible ceiling fan"))
        play(output)

        now++
        assertNull(say("Do you see my table fan?"))
        val specific = pending()
        assertFalse(specific.matchesSearchLabel("ceiling fan"))
        scene("still-ceiling-fan", firstLabel = "ceiling fan")
        assertTrue(requireNotNull(boundary.pollVisualRequest(specific)).speech.contains("couldn't identify"))
    }

    @Test fun phoneticRecoveryUsesTheAvailableVocabularyAndClarifiesCollisions() {
        boundary.noteVisualVocabulary(token, setOf("headphones", "charger", "bottle"))
        assertNull(say("Could you find my head fauns?"))
        assertEquals("headphones", pending().searchLabel)
        boundary.interruptVoice()
        assertNull(say("Can you see het fauns?"))
        assertEquals("headphones", pending().searchLabel)
        boundary.interruptVoice()
        assertNull(say("Where did I keep my charger?"))
        assertEquals("charger", pending().searchLabel)
        boundary.interruptVoice()
        play(requireNotNull(say("Find my charger", "Find my headphones")).also {
            assertTrue(it.speech.contains("charger or headphones"))
        })
        boundary.noteVisualVocabulary(token, setOf("headphones", "heed fens"))
        play(requireNotNull(say("Find my head fauns")).also {
            assertTrue(it.speech.contains("headphones or heed fens"))
        })
        boundary.noteVisualVocabulary(token, setOf("headphones", "heat vens"))
        assertTrue(requireNotNull(say("Find my het fauns")).speech.contains("headphones or heat vens"))
        assertFalse(boundary.needsVisualDetection(token))
    }

    @Test fun aSceneFollowUpUsesFreshEvidenceAndSkipsLabelsAlreadySpoken() {
        assertNull(say("What can you see?"))
        scene("first-view")
        play(requireNotNull(boundary.pollVisualRequest(pending())))
        assertNull(say("What else can you see now?"))
        val followUp = pending()
        assertNull(boundary.pollVisualRequest(followUp))
        scene("later-view", pair = true)
        val answer = requireNotNull(boundary.pollVisualRequest(followUp)).speech
        assertTrue(answer.contains("bottle"))
        assertFalse(answer.contains("cup"))
    }

    @Test fun nearAnObjectUsesOnlyDistinctCurrentImageCandidates() {
        boundary.noteVisualVocabulary(token, setOf("laptop", "bottle"))
        assertNull(say("Is there anything beside my laptop?"))
        val request = pending()
        assertNull(boundary.pollVisualRequest(request))
        scene("close-to-laptop", pair = true, firstLabel = "laptop", nearby = true)
        assertTrue(requireNotNull(boundary.pollVisualRequest(request)).speech.contains(
            "camera image, possible matches close to the laptop include bottle"))
    }

    @Test fun expiredPlaybackReacquiresOnceAndNeverReusesTheOldObservation() {
        assertNull(say("Can you see the bottle?"))
        scene("first-bottle", pair = true)
        val old = requireNotNull(boundary.pollVisualRequest(pending()))
        assertTrue(boundary.acceptVoice(old))
        assertTrue(boundary.commitVoiceStart(old))
        now = old.startByNs
        assertFalse(boundary.acknowledgeVoice(old, VoiceDelivery.STARTED))
        val retry = requireNotNull(boundary.refreshVisualAnswer(old))
        assertNull(boundary.pollVisualRequest(retry))
        assertTrue(boundary.needsVisualDetection(token))
        scene("second-bottle", pair = true)
        val fresh = requireNotNull(boundary.pollVisualRequest(retry))
        assertTrue(fresh.speech.contains("possible bottle"))
        now = fresh.startByNs
        assertFalse(boundary.acceptVoice(fresh))
        val exhausted = requireNotNull(boundary.refreshVisualAnswer(fresh))
        assertFalse(boundary.needsVisualDetection(token))
        assertEquals(VoiceFeedback.VISUAL_EVIDENCE_EXPIRED, boundary.pollVisualRequest(exhausted)?.message)
    }

    @Test fun acquisitionRejectionHasDistinctFeedbackAndStopCancelsPlaybackRecovery() {
        assertNull(say("Find the cup."))
        val request = pending()
        boundary.noteVisualFailure(request, VisualCaptureFailure.EVIDENCE_REJECTED)
        now = request.deadlineNs
        play(requireNotNull(boundary.pollVisualRequest(request)).also {
            assertEquals(VoiceFeedback.VISUAL_EVIDENCE_REJECTED, it.message)
        })
        assertNull(say("Find the cup."))
        scene("expiring-cup")
        val ticket = requireNotNull(boundary.pollVisualRequest(pending()))
        now = ticket.startByNs
        assertFalse(boundary.acceptVoice(ticket))
        boundary.interruptVoice()
        assertNull(boundary.refreshVisualAnswer(ticket))
        assertNull(boundary.pendingVisualRequest(token))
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

    @Test fun visibilityFollowUpClarifiesOrChecksTheNamedTargetInANewFrame() {
        play(requireNotNull(say("Can you see it now?")).also {
            assertTrue(it.speech.contains("Which object"))
        })
        assertNull(say("Can you see the bottle yet?"))
        val first = pending()
        scene("bottle-absent")
        play(requireNotNull(boundary.pollVisualRequest(first)).also {
            assertTrue(it.speech.contains("couldn't identify"))
        })
        now++
        assertNull(say("Can you see it now?", "Is it visible this time?", "Do you spot it yet?"))
        val retry = pending()
        assertNull(boundary.pollVisualRequest(retry))
        scene("bottle-visible", pair = true)
        assertTrue(requireNotNull(boundary.pollVisualRequest(retry)).speech.contains("possible bottle"))
    }

    @Test fun countUsesDistinctCurrentImageCandidatesAndAbstainsOnOverlap() {
        assertNull(say("How many cups can you see now?", "Count the cups."))
        val request = pending()
        scene("count-separate", pair = true, duplicate = true)
        play(requireNotNull(boundary.pollVisualRequest(request)).also {
            assertTrue(it.speech.contains("2 possible matches"))
        })
        assertNull(say("How many cups are visible?"))
        val overlap = pending()
        scene("count-overlapping", pair = true, duplicate = true, overlap = true)
        assertTrue(requireNotNull(boundary.pollVisualRequest(overlap)).speech.contains("overlap"))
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
