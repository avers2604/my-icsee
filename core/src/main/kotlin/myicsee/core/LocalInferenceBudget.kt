package myicsee.core

/** One worker lease across lens/session switches; no queue, image retention or worker ownership. */
class LocalInferenceBudget {
    class Ticket internal constructor(
        val epoch: Long,
        val capturedMs: Long,
    )

    private var epoch = 0L
    private var running = false
    private var occupied: Ticket? = null
    private var lastClock = -1L
    private var lastStart = -1L
    private var lastCapture = -1L

    @Synchronized
    fun start(newEpoch: Long) {
        require(newEpoch > epoch)
        epoch = newEpoch
        running = true
        lastCapture = -1L
    }

    @Synchronized
    fun stop() {
        running = false
    }

    @Synchronized
    fun tryAcquire(
        frameEpoch: Long,
        capturedMs: Long,
        nowMs: Long,
    ): Ticket? {
        if (!running || frameEpoch != epoch || !advanceClock(nowMs)) return null
        if (occupied != null || capturedMs < 0 || capturedMs > nowMs) return null
        if (nowMs - capturedMs > MAX_AGE_MS || capturedMs <= lastCapture) return null
        if (lastStart >= 0 && nowMs - lastStart < MIN_INTERVAL_MS) return null
        val ticket = Ticket(epoch, capturedMs)
        occupied = ticket
        lastStart = nowMs
        lastCapture = capturedMs
        return ticket
    }

    /** Retire an unsupported frame without releasing the occupied worker slot. */
    @Synchronized
    internal fun rejectFrame(
        frameEpoch: Long,
        capturedMs: Long,
        nowMs: Long,
    ): Boolean {
        if (!running || frameEpoch != epoch || !advanceClock(nowMs)) return false
        val invalidTimestamp = capturedMs < 0 || capturedMs > nowMs
        val staleFrame = nowMs - capturedMs > MAX_AGE_MS || capturedMs <= lastCapture
        if (invalidTimestamp || staleFrame) {
            return false
        }
        lastCapture = capturedMs
        return true
    }

    /** Call only when the worker actually exits. Returns whether its result may be delivered. */
    @Synchronized
    fun finish(
        ticket: Ticket,
        nowMs: Long,
    ): Boolean {
        if (occupied !== ticket) return false
        occupied = null
        val validClock = advanceClock(nowMs)
        return validClock &&
            running &&
            ticket.epoch == epoch &&
            nowMs >= ticket.capturedMs &&
            nowMs - ticket.capturedMs <= MAX_AGE_MS
    }

    /** Use after failure/worker exit, never as a timeout while inference is still running. */
    @Synchronized
    fun discard(ticket: Ticket) {
        if (occupied === ticket) occupied = null
    }

    private fun advanceClock(nowMs: Long): Boolean {
        if (nowMs < 0 || nowMs < lastClock) return false
        lastClock = nowMs
        return true
    }

    companion object {
        const val MIN_INTERVAL_MS = 250L
        const val MAX_AGE_MS = 500L
    }
}
