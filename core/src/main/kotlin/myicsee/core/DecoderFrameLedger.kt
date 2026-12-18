package myicsee.core

/** Single decoder-owner metadata ledger for strictly increasing submitted PTS tags.
 * Output may be reordered. Each tag is consumed once, with bounded local receipt age.
 * Receipt time is NOT remote camera capture time; the owner must establish stream freshness
 * separately before using a result for control. No media buffers or wall clock are stored.
 */
class DecoderFrameLedger(
    private val capacity: Int = MAX_PENDING,
) {
    private var epoch = 0L
    private var running = false
    private var lastClock = -1L
    private var lastPts = -1L
    private var lastReceipt = -1L
    private val pending = LinkedHashMap<Long, Long>()

    init {
        require(capacity in 1..MAX_PENDING)
    }

    fun start(newEpoch: Long) {
        require(newEpoch > epoch)
        epoch = newEpoch
        running = true
        lastPts = -1L
        lastReceipt = -1L
        pending.clear()
    }

    fun stop() {
        running = false
        pending.clear()
    }

    /** Record once immediately before submission; never reuse refused tags in this epoch. */
    fun record(
        frameEpoch: Long,
        ptsUs: Long,
        receivedMs: Long,
        nowMs: Long,
    ): Boolean {
        if (!running || frameEpoch != epoch || !advance(nowMs)) return false
        val reordered = ptsUs <= lastPts || receivedMs < 0 || receivedMs < lastReceipt
        val expired = receivedMs > nowMs || nowMs - receivedMs > MAX_AGE_MS
        if (reordered || expired) {
            return false
        }
        lastPts = ptsUs
        lastReceipt = receivedMs
        val available = pending.size < capacity
        if (available) pending[ptsUs] = receivedMs
        return available
    }

    /** Null means unknown, duplicate, retired or too old. Never synthesize receipt from PTS. */
    fun consume(
        frameEpoch: Long,
        ptsUs: Long,
        nowMs: Long,
    ): Long? {
        if (!running || frameEpoch != epoch || !advance(nowMs)) return null
        return pending.remove(ptsUs)
    }

    private fun advance(nowMs: Long): Boolean {
        if (nowMs < 0 || nowMs < lastClock) {
            stop()
            return false
        }
        lastClock = nowMs
        pending.entries.removeAll { nowMs - it.value > MAX_AGE_MS }
        return true
    }

    private companion object {
        const val MAX_PENDING = 64
        const val MAX_AGE_MS = 500L
    }
}
