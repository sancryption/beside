package com.beside.core.contracts

/** Sole-owner synchronous lease. No pixel handle can escape this shell's metadata callback. */
class FrameOwner(
    private val nowNs: () -> Long,
    private val expiresAtNs: Long,
    private val releaseUnderlying: () -> Unit,
) {
    enum class State { OPEN, DRAINING, CLOSED, RELEASE_FAILED }
    var state: State = State.OPEN
        private set
    private var reading = false

    @Synchronized fun <T> read(block: () -> T): T {
        check(state == State.OPEN && !reading && nowNs() < expiresAtNs) { "Lease unavailable or expired" }
        reading = true
        try { return block() } finally {
            reading = false
            if (state == State.DRAINING) closeOnce()
            // A deadline revokes admission; it never frees memory from an active native reader.
            check(nowNs() < expiresAtNs) { "Frame reader exceeded lease deadline" }
        }
    }

    @Synchronized fun drain() {
        if (state != State.OPEN) return
        state = State.DRAINING
        if (!reading) closeOnce()
    }

    private fun closeOnce() {
        // Claim before native invocation: a throwing close is quarantined, never retried.
        state = State.CLOSED
        try { releaseUnderlying() } catch (failure: Exception) {
            state = State.RELEASE_FAILED
            throw failure
        }
    }
}
