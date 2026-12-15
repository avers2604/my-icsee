package myicsee.core

/** Main-thread session identity. Queued work from a replaced session is stale. */
class PreviewSessionEpoch {
    class Ticket internal constructor()

    private var current: Ticket? = null

    fun begin(): Ticket = Ticket().also { current = it }

    fun isCurrent(ticket: Ticket): Boolean = current === ticket

    fun invalidate() {
        current = null
    }
}
