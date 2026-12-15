package myicsee.core

/** Main-thread-only, one-shot delivery of an owned preview result. */
class PreviewDelivery<T : Any>(
    callback: (T?) -> Unit,
    private val discard: (T) -> Unit,
) {
    private var callback: ((T?) -> Unit)? = callback
    private var pending: T? = null
    private var completed = false
    private var invalidated = false

    /** Returns true exactly once, when the caller must schedule delivery. */
    fun complete(value: T?): Boolean {
        if (completed || callback == null) {
            value?.let(discard)
            return false
        }
        completed = true
        if (invalidated) value?.let(discard) else pending = value
        return true
    }

    /** Drop a stale frame, but retain the terminal null callback to clear UI state. */
    fun invalidate() {
        invalidated = true
        val old = pending
        pending = null
        old?.let(discard)
    }

    fun deliver() {
        if (!completed) return
        val target = callback ?: return
        val value = pending
        callback = null
        pending = null
        target(value)
    }

    /** Used when the main handler refuses to enqueue delivery. */
    fun abandon() {
        callback = null
        completed = true
        invalidate()
    }
}
