package myicsee.core

/** Main-thread accounting for retained stills, oldest insertion/replacement evicted first. */
class FrameRetention<K>(
    private val maxCount: Int,
    private val maxBytes: Long,
) {
    init {
        require(maxCount > 0 && maxBytes > 0)
    }

    private val entries = LinkedHashMap<K, Long>()
    private var total = 0L
    private var closed = false

    fun isClosed() = closed

    fun close() {
        closed = true
        clear()
    }

    fun bytes() = total

    fun admit(
        key: K,
        bytes: Long,
    ): List<K>? {
        if (closed || bytes <= 0 || bytes > maxBytes) return null
        remove(key)
        val evicted = mutableListOf<K>()
        while (entries.size >= maxCount || total > maxBytes - bytes) {
            val oldest = entries.keys.first()
            remove(oldest)
            evicted.add(oldest)
        }
        entries[key] = bytes
        total += bytes
        return evicted
    }

    fun remove(key: K) {
        entries.remove(key)?.let { total -= it }
    }

    fun clear() {
        entries.clear()
        total = 0L
    }
}

/** Main-thread, one pending thumbnail; invalidation rejects results from obsolete UI rows. */
class ThumbnailRequestGate {
    class Ticket internal constructor()

    private var pending: Ticket? = null

    fun begin(): Ticket = Ticket().also { pending = it }

    fun complete(ticket: Ticket): Boolean {
        if (pending !== ticket) return false
        pending = null
        return true
    }

    fun invalidate(): Boolean {
        val hadPending = pending != null
        pending = null
        return hadPending
    }
}
