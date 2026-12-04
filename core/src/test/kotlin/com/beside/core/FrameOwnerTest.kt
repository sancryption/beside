package com.beside.core

import com.beside.core.contracts.FrameOwner
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class FrameOwnerTest {
    @Test fun expiredLeaseCannotReadAndStillReleases() {
        var closes = 0; var read = false
        val frame = FrameOwner({ 100L }, 100L) { closes++ }
        assertThrows(IllegalStateException::class.java) { frame.read { read = true } }
        assertFalse(read)
        frame.drain(); assertEquals(1, closes)
    }
    @Test fun readerOverrunFailsAfterExitAndDoesNotForceEarlyFree() {
        var now = 0L; var closes = 0
        val frame = FrameOwner({ now }, 100L) { closes++ }
        assertThrows(IllegalStateException::class.java) {
            try { frame.read { now = 100L; assertEquals(0, closes) } } finally { frame.drain() }
        }
        assertEquals(1, closes)
    }
    @Test fun duplicateDrainInvokesUnderlyingReleaseOnce() {
        var closes = 0; val frame = FrameOwner({ 0L }, 1L) { closes++ }
        frame.read { assertEquals(0, closes) }; frame.drain(); frame.drain()
        assertEquals(1, closes)
        assertThrows(IllegalStateException::class.java) { frame.read { } }
    }
    @Test fun exceptionStillAllowsFinallyRelease() {
        var closes = 0; val frame = FrameOwner({ 0L }, 1L) { closes++ }
        assertThrows(IllegalArgumentException::class.java) {
            try { frame.read { throw IllegalArgumentException("synthetic") } } finally { frame.drain() }
        }
        assertEquals(1, closes)
    }
    @Test fun cancellationInsideReadWaitsForReaderExit() {
        var closes = 0; val frame = FrameOwner({ 0L }, 1L) { closes++ }
        frame.read { frame.drain(); assertEquals(0, closes) }
        assertEquals(1, closes)
    }
    @Test fun nativeCloseFailureNeverRetried() {
        var attempts = 0; val frame = FrameOwner({ 0L }, 1L) { attempts++; error("synthetic close failure") }
        assertThrows(IllegalStateException::class.java) { frame.drain() }
        frame.drain(); assertEquals(1, attempts)
        assertEquals(FrameOwner.State.RELEASE_FAILED, frame.state)
    }
    @Test fun concurrentDrainCannotFreeActiveReader() {
        val entered = CountDownLatch(1); val exit = CountDownLatch(1)
        val released = CountDownLatch(1)
        val frame = FrameOwner({ 0L }, 1L) { released.countDown() }
        val reader = thread { frame.read { entered.countDown(); check(exit.await(2, TimeUnit.SECONDS)) } }
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        val cancel = thread { frame.drain() }
        assertEquals(1L, released.count)
        exit.countDown(); reader.join(2_000); cancel.join(2_000)
        assertFalse(reader.isAlive); assertFalse(cancel.isAlive)
        assertEquals(0L, released.count)
    }
}
