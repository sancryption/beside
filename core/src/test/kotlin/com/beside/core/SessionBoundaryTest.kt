package com.beside.core

import com.beside.core.safety.*
import org.junit.Assert.*
import org.junit.Test

class SessionBoundaryTest {
    private var now = 100L
    private fun boundary() = SessionBoundary({ now }, DevelopmentCapturePolicy(1_000), "test-process")
    private fun capture(b: SessionBoundary): CaptureToken {
        b.foreground(true); b.start(); b.permissions(true); b.enableCamera(true)
        return b.snapshot().token!!
    }

    @Test fun noCaptureWithoutExplicitStart() {
        val b = boundary(); b.foreground(true); b.permissions(true); b.enableCamera(true)
        assertEquals(CaptureState.INACTIVE, b.snapshot().state)
    }
    @Test fun foregroundMustBeExplicitlyEstablished() {
        val b = boundary(); b.start(); b.permissions(true); b.enableCamera(true)
        assertEquals(CaptureState.READY, b.snapshot().state)
        assertFalse(b.admits(b.snapshot().token!!))
    }
    @Test fun permissionAndConsentBothRequired() {
        val b = boundary(); b.foreground(true); b.start(); b.enableCamera(true)
        assertEquals(CaptureState.READY, b.snapshot().state)
        b.permissions(true); b.enableCamera(false)
        assertEquals(CaptureState.READY, b.snapshot().state)
    }
    @Test fun cameraActiveOnlyAfterAcceptedFrame() {
        val b = boundary(); val t = capture(b)
        assertFalse(b.snapshot().cameraConfirmed)
        assertTrue(b.frameArrived(t)); assertTrue(b.snapshot().cameraConfirmed)
    }
    @Test fun stopFencesLateFramesAndNewSession() {
        val b = boundary(); val old = capture(b)
        b.stop(); assertFalse(b.frameArrived(old))
        val next = capture(b)
        assertTrue(next.session > old.session)
        assertFalse(b.frameArrived(old)); assertTrue(b.frameArrived(next))
    }
    @Test fun pauseResumeDoesNotAutomaticallyCapture() {
        val b = boundary(); val old = capture(b)
        b.pause(); b.resume()
        assertEquals(CaptureState.READY, b.snapshot().state)
        assertFalse(b.admits(old))
        b.enableCamera(false); assertEquals(CaptureState.READY, b.snapshot().state)
    }
    @Test fun permissionRevocationCancelsCapture() {
        val b = boundary(); val t = capture(b); b.permissions(false)
        assertFalse(b.admits(t)); assertEquals(CaptureState.PAUSED, b.snapshot().state)
    }
    @Test fun backgroundRequiresExplicitResumeAndConsent() {
        val b = boundary(); val t = capture(b); b.foreground(false); b.resume()
        assertEquals(CaptureState.PAUSED, b.snapshot().state)
        b.foreground(true); assertFalse(b.admits(t))
        assertEquals(CaptureState.PAUSED, b.snapshot().state)
    }
    @Test fun exactDeadlineRejectsFrame() {
        val b = boundary(); val t = capture(b); now = 1_100
        assertFalse(b.frameArrived(t))
        assertEquals(ControlMessage.CAPTURE_EXPIRED, b.authorizedStatus())
    }
    @Test fun foreignNamespaceCannotAuthorize() {
        val b = boundary(); val t = capture(b)
        assertFalse(b.admits(t.copy(processNamespace = "foreign")))
    }
    @Test fun cleanupFaultLatchesAcrossStopAndRestart() {
        val b = boundary(); capture(b); b.pause(); b.cleanupFailed(); b.stop(); b.start(); b.resume()
        assertEquals(CaptureState.FAULT, b.snapshot().state)
        assertEquals(ControlMessage.CLEANUP_FAILED, b.authorizedStatus())
    }
    @Test fun lateCameraFailureCannotSuspendNewSession() {
        val b = boundary(); val old = capture(b); b.stop(); val next = capture(b)
        b.fail(old); assertTrue(b.admits(next))
    }
    @Test fun everyTaskCategoryFailsClosed() {
        val b = boundary()
        TaskCategory.entries.forEach {
            assertEquals(if (it == TaskCategory.BOUNDED_TABLETOP) TaskRejection.IMPLEMENTATION_UNAVAILABLE
                else TaskRejection.PROHIBITED, b.rejectTask(it))
        }
    }
    @Test fun invalidDevelopmentPolicyRejected() {
        assertThrows(IllegalArgumentException::class.java) { DevelopmentCapturePolicy(0) }
        assertThrows(IllegalArgumentException::class.java) { DevelopmentCapturePolicy(600_000_000_001) }
    }
    @Test fun repeatedStartDoesNotAllocateOrRestartCapture() {
        val b = boundary(); val t = capture(b); b.start()
        assertEquals(t, b.snapshot().token)
    }
}
