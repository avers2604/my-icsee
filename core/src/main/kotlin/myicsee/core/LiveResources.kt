package myicsee.core

private const val INITIAL_DELAY_NS = 60_000_000L
private const val MAX_EARLY_NS = 250_000_000L
private const val MAX_LATE_NS = 100_000_000L
private const val NS_PER_US = 1000L
private const val STREAM_LIMIT_US = 135_000_000L

/** Admission tokens, not measured hardware capacity. A lease is held until worker teardown finishes. */
class LiveDecoderPool(
    private val limit: Int,
) {
    init {
        require(limit in 1..2)
    }

    private val leases = mutableMapOf<Any, Lease>()

    @Synchronized fun acquire(owner: Any): Lease? {
        if (owner in leases || leases.size >= limit) return null
        return Lease(owner).also { leases[owner] = it }
    }

    @Synchronized fun inUse() = leases.size

    @Synchronized private fun release(
        owner: Any,
        lease: Lease,
    ) {
        if (leases[owner] === lease) leases.remove(owner)
    }

    inner class Lease internal constructor(
        private val owner: Any,
    ) : AutoCloseable {
        override fun close() {
            release(owner, this)
        }
    }
}

/** Diagnostic presentation policy: fixed 60ms initial headroom, no queue growth/reanchoring on lag. */
class LiveRenderClock {
    private var basePts: Long? = null
    private var baseNs = 0L
    private var lastPts: Long? = null

    fun reset() {
        basePts = null
        lastPts = null
    }

    /** Uses System.nanoTime timebase. Null means drop decoded output, never compressed input. */
    fun targetNs(
        ptsUs: Long,
        nowNs: Long,
    ): Long? {
        if (ptsUs < 0 || lastPts?.let { ptsUs <= it } == true) return null
        val first =
            basePts ?: ptsUs.also {
                basePts = it
                baseNs = nowNs + INITIAL_DELAY_NS
            }
        val relative = ptsUs - first
        if (relative !in 0L..STREAM_LIMIT_US) return null
        val target = baseNs + relative * NS_PER_US
        val ahead = target - nowNs
        return if (ahead in -MAX_LATE_NS..MAX_EARLY_NS) {
            lastPts = ptsUs
            if (ahead < 0) nowNs else target
        } else {
            null
        }
    }
}
