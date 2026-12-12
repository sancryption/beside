package com.beside.core

import com.beside.core.goals.GoalFamily
import com.beside.core.goals.GoalStatus
import com.beside.core.safety.*
import org.junit.Assert.*
import org.junit.Test

class VoiceBoundaryTest {
    private var now = 100L
    private val boundary = SessionBoundary({ now }, namespace = "voice-test")

    private fun start(): CaptureToken {
        boundary.foreground(true)
        return requireNotNull(boundary.start().token)
    }

    private fun turn(token: CaptureToken = requireNotNull(boundary.snapshot().token)): RecognitionTurn {
        assertTrue(boundary.consentToVoice(token))
        return requireNotNull(boundary.beginRecognition(token, "fixture"))
    }

    private fun result(turn: RecognitionTurn, vararg alternatives: String, final: Boolean = true) =
        boundary.receiveTranscript(TranscriptCandidate(turn, now, alternatives.toList(), final))

    @Test fun expiredCameraCaptureCannotKeepVoiceConsent() {
        var clock = 100L
        val scoped = SessionBoundary({ clock }, DevelopmentCapturePolicy(maxCaptureNs = 10L), "voice-expiry")
        val token = requireNotNull(scoped.start().token)
        scoped.foreground(true)
        scoped.permissions(true)
        scoped.enableCamera(true)
        assertTrue(scoped.consentToVoice(token))
        clock = 110L
        assertFalse(scoped.consentToVoice(token))
        assertNull(scoped.beginRecognition(token, "fixture"))
        assertEquals(CaptureState.PAUSED, scoped.snapshot().state)
    }

    @Test fun consentAndForegroundAreRequired() {
        val token = requireNotNull(boundary.start().token)
        assertFalse(boundary.consentToVoice(token))
        boundary.foreground(true)
        assertNull(boundary.beginRecognition(token, "fixture"))
        val input = turn(token)
        boundary.revokeVoice()
        assertNull(result(input, "stop"))
        assertNull(boundary.beginRecognition(token, "fixture"))
        assertEquals(CaptureState.READY, boundary.snapshot().state)
    }

    @Test fun partialAndAmbiguousTranscriptsDoNotControlTheSession() {
        val input = turn(start())
        assertNull(result(input, "stop", final = false))
        assertNull(result(input, "pause", final = false))
        assertEquals(VoiceFeedback.ASK_AGAIN, result(input, "stop", "pause")?.message)
        assertEquals(CaptureState.READY, boundary.snapshot().state)
        assertNull(result(input, "stop"))
        boundary.interruptVoice()
        assertNull(result(turn(), "   "))
    }

    @Test fun onlyExactBoundedVariationsAreAccepted() {
        assertEquals(SpokenCommand.STOP, interpretSpeech(listOf("Please stop.", "End the session")))
        assertEquals(SpokenCommand.PACK, interpretSpeech(listOf("Help me with Pack-A please")))
        assertEquals(SpokenCommand.PACK, interpretSpeech(listOf("Start the packing task")))
        assertEquals(SpokenCommand.SORT, interpretSpeech(listOf("Start the sorting task")))
        assertEquals(SpokenCommand.PAUSE, interpretSpeech(listOf("Hold the session")))
        assertEquals(SpokenCommand.RESUME, interpretSpeech(listOf("Continue the session")))
        assertEquals(SpokenCommand.UNKNOWN, interpretSpeech(listOf("do not stop")))
        assertEquals(SpokenCommand.UNKNOWN, interpretSpeech(listOf("sort bee")))
        assertEquals(SpokenCommand.UNKNOWN, interpretSpeech(listOf("stop", "stock")))
        assertEquals(SpokenCommand.UNKNOWN, interpretSpeech(listOf("sort b", "sort a")))
        assertEquals(SpokenCommand.UNKNOWN, interpretSpeech(listOf("stop" + " ".repeat(125))))
    }

    @Test fun futureAndExpiredRecognitionCannotStop() {
        val input = turn(start())
        assertNull(boundary.receiveTranscript(TranscriptCandidate(input, now + 1, listOf("stop"), true)))
        now = input.deadlineNs
        assertNull(result(input, "stop"))
        boundary.endRecognition(input)
        assertEquals(CaptureState.READY, boundary.snapshot().state)
    }

    @Test fun stopAndBackgroundFenceTheOldTurnAcrossSessions() {
        val first = start()
        val input = turn(first)
        boundary.foreground(false)
        assertNull(result(input, "stop"))
        assertEquals(CaptureState.PAUSED, boundary.snapshot().state)
        boundary.stop()
        val second = start()
        assertNotEquals(first.session, second.session)
        val next = turn(second)
        assertNull(result(input, "stop"))
        assertNull(result(next, "please stop"))
        assertEquals(CaptureState.INACTIVE, boundary.snapshot().state)
        assertNull(result(next, "stop"))
    }

    @Test fun pausedVoiceCanResumeWithFreshConsent() {
        val token = start()
        val ambiguous = requireNotNull(result(turn(token), "pause", "paws"))
        assertEquals(VoiceFeedback.PAUSE_CLARIFICATION, ambiguous.message)
        assertEquals(CaptureState.READY, boundary.snapshot().state)
        boundary.interruptVoice()
        assertNull(result(turn(token), "please pause session"))
        assertEquals(CaptureState.PAUSED, boundary.snapshot().state)
        val paused = requireNotNull(boundary.snapshot().token)
        assertNull(boundary.beginRecognition(paused, "fixture"))
        assertNull(result(turn(paused), "pack a"))
        assertNull(result(turn(paused), "resume"))
        assertEquals(CaptureState.READY, boundary.snapshot().state)
        assertNull(boundary.beginRecognition(paused, "fixture"))
    }

    @Test fun supportedRequestsUseGoalManagerAndRemainUnactivated() {
        val token = start()
        val blocked = requireNotNull(result(turn(token), "pack a"))
        assertEquals(VoiceFeedback.CAMERA_REQUIRED, blocked.message)
        boundary.interruptVoice()
        boundary.permissions(true)
        boundary.enableCamera(true)
        assertEquals(VoiceFeedback.GOAL_PENDING, result(turn(token), "help me with sort b")?.message)
        val goal = requireNotNull(boundary.goalDiagnostics())
        assertEquals(GoalFamily.SORT_B, goal.requirements?.family)
        assertEquals(GoalStatus.AWAITING_CLARIFICATION, goal.status)
        assertNull(boundary.taskDiagnostics()?.task)
        assertNull(boundary.verificationDiagnostics())
        boundary.interruptVoice()
        assertEquals(VoiceFeedback.GOAL_CANCELLED, result(turn(token), "cancel the request")?.message)
        assertEquals(GoalStatus.CANCELLED, boundary.goalDiagnostics()?.status)
    }

    @Test fun handsFreeConversationCanInterruptPauseResumeAndStopWithoutReconsent() {
        val token = start()
        boundary.permissions(true)
        boundary.enableCamera(true)
        assertTrue(boundary.consentToVoice(token, handsFree = true))
        fun input(context: CaptureToken) = requireNotNull(boundary.beginRecognition(context, "fixture"))

        val help = requireNotNull(result(input(token), "what can I say"))
        assertTrue(boundary.acceptVoice(help))
        assertTrue(boundary.commitVoiceStart(help))
        assertTrue(boundary.acknowledgeVoice(help, VoiceDelivery.STARTED))
        assertTrue(boundary.acknowledgeVoice(help, VoiceDelivery.COMPLETED))

        val reply = requireNotNull(result(input(token), "repeat that"))
        assertTrue(boundary.acceptVoice(reply))
        assertTrue(boundary.commitVoiceStart(reply))
        assertTrue(boundary.acknowledgeVoice(reply, VoiceDelivery.STARTED))
        assertNull(boundary.beginRecognition(token, "fixture"))
        boundary.interruptVoice()
        assertEquals(VoiceDelivery.INTERRUPTED, boundary.voiceDelivery())

        val pause = input(token)
        assertNull(result(pause, "pause the session"))
        val paused = requireNotNull(boundary.snapshot().token)
        assertNotEquals(token, paused)
        assertTrue(boundary.hasHandsFreeConsent(paused))
        assertFalse(boundary.hasVoiceConsent(token))
        assertNull(result(pause, "resume"))
        assertNull(result(input(paused), "start the packing task"))
        assertEquals(CaptureState.PAUSED, boundary.snapshot().state)
        assertNull(result(input(paused), "resume the session"))
        assertEquals(CaptureState.READY, boundary.snapshot().state)
        assertFalse(boundary.admits(paused))
        assertTrue(boundary.hasHandsFreeConsent(paused))

        assertNull(result(input(paused), "stop"))
        assertEquals(CaptureState.INACTIVE, boundary.snapshot().state)
        assertFalse(boundary.hasHandsFreeConsent(paused))
    }

    @Test fun nonSpokenPauseAndBackgroundRevokeHandsFreeConsent() {
        val token = start()
        assertTrue(boundary.consentToVoice(token, handsFree = true))
        val paused = requireNotNull(boundary.pause().token)
        assertFalse(boundary.hasVoiceConsent(paused))
        assertTrue(boundary.consentToVoice(paused, handsFree = true))
        boundary.foreground(false)
        boundary.foreground(true)
        assertFalse(boundary.hasHandsFreeConsent(paused))
        assertNull(boundary.beginRecognition(paused, "fixture"))
    }

    @Test fun queuedOutputCannotStartAfterExpiryOrGenerationChange() {
        val first = requireNotNull(result(turn(start()), "help"))
        assertTrue(boundary.acceptVoice(first))
        now = first.startByNs
        assertFalse(boundary.commitVoiceStart(first))
        assertEquals(VoiceDelivery.CANCELLED_BEFORE_START, boundary.voiceDelivery())
        val second = requireNotNull(result(turn(), "help"))
        boundary.pause()
        assertFalse(boundary.acceptVoice(second))
        assertFalse(boundary.acknowledgeVoice(second, VoiceDelivery.COMPLETED))
    }

    @Test fun playbackAcknowledgmentIsOrderedAndCannotAdvanceATask() {
        val output = requireNotNull(result(turn(start()), "help"))
        assertFalse(boundary.acknowledgeVoice(output, VoiceDelivery.STARTED))
        assertTrue(boundary.acceptVoice(output))
        assertNull(boundary.beginRecognition(output.token, "fixture"))
        assertFalse(boundary.acceptVoice(output))
        assertTrue(boundary.commitVoiceStart(output))
        assertFalse(boundary.acknowledgeVoice(output, VoiceDelivery.COMPLETED))
        assertTrue(boundary.acknowledgeVoice(output, VoiceDelivery.STARTED))
        assertFalse(boundary.acknowledgeVoice(output, VoiceDelivery.STARTED))
        assertTrue(boundary.acknowledgeVoice(output, VoiceDelivery.COMPLETED))
        assertFalse(boundary.acknowledgeVoice(output, VoiceDelivery.COMPLETED))
        assertNull(boundary.taskDiagnostics()?.task)
        assertNull(boundary.verificationDiagnostics())
        assertEquals(VoiceFeedback.HELP, result(turn(), "repeat that")?.message)
    }

    @Test fun affectedGoalChangeRevokesPendingSpeech() {
        start()
        boundary.permissions(true)
        boundary.enableCamera(true)
        val output = requireNotNull(result(turn(), "pack a"))
        assertTrue(boundary.acceptVoice(output))
        boundary.submitGoal("SORT-B")
        assertFalse(boundary.ownsVoice(output))
        assertFalse(boundary.commitVoiceStart(output))
    }

    @Test fun cancellationAndUnknownDeliveryNeverBecomeCompletionOrReplay() {
        val first = requireNotNull(result(turn(start()), "help"))
        assertTrue(boundary.acceptVoice(first))
        assertTrue(boundary.commitVoiceStart(first))
        boundary.interruptVoice()
        assertEquals(VoiceDelivery.UNKNOWN, boundary.voiceDelivery())
        assertFalse(boundary.acknowledgeVoice(first, VoiceDelivery.STARTED))
        val second = requireNotNull(result(turn(), "repeat"))
        assertEquals(VoiceFeedback.NOTHING_TO_REPEAT, second.message)
        assertTrue(boundary.acceptVoice(second))
        assertTrue(boundary.commitVoiceStart(second))
        assertTrue(boundary.acknowledgeVoice(second, VoiceDelivery.STARTED))
        boundary.interruptVoice()
        assertEquals(VoiceDelivery.INTERRUPTED, boundary.voiceDelivery())
        assertFalse(boundary.acknowledgeVoice(second, VoiceDelivery.COMPLETED))
        val third = requireNotNull(result(turn(), "help"))
        now = third.finishByNs
        assertFalse(boundary.acknowledgeVoice(third, VoiceDelivery.COMPLETED))
        assertEquals(VoiceDelivery.UNKNOWN, boundary.voiceDelivery())
    }
}
