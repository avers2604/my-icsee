package myicsee.core

/** Small immutable result only; never carries pixel buffers or a runtime handle. */
data class LocalObservationEnvelope(
    val epoch: Long,
    val capturedMs: Long,
    val result: PersonObservation,
)

/** Latest-only worker-to-UI handoff. No callback, thread, timer or queue ownership.
 * Start/stop and offer/take may occur on different threads. Consumers still apply
 * the UI clock and epoch fence at delivery time; admission here is not freshness.
 */
class LocalObservationMailbox {
    private var epoch = 0L
    private var running = false
    private var newestCapture = -1L
    private var pending: LocalObservationEnvelope? = null

    @Synchronized
    fun start(newEpoch: Long) {
        require(newEpoch > epoch)
        epoch = newEpoch
        running = true
        newestCapture = -1L
        pending = null
    }

    @Synchronized
    fun stop() {
        running = false
        pending = null
    }

    @Synchronized
    fun offer(
        frameEpoch: Long,
        capturedMs: Long,
        result: PersonObservation,
    ): Boolean {
        if (!running || frameEpoch != epoch || capturedMs <= newestCapture) return false
        newestCapture = capturedMs
        pending = LocalObservationEnvelope(frameEpoch, capturedMs, result)
        return true
    }

    @Synchronized
    fun take(): LocalObservationEnvelope? = pending.also { pending = null }
}
