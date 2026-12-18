package myicsee.core

/** Main-thread session identity. An old operation cannot finish or mutate a new session. */
class HomeOperationGate {
    class Ticket internal constructor()

    private var running = false
    private var active: Ticket? = null

    fun start() {
        active = null
        running = true
    }

    fun stop() {
        running = false
        active = null
    }

    fun isRunning(): Boolean = running

    fun begin(): Ticket? {
        if (!running || active != null) return null
        return Ticket().also { active = it }
    }

    fun accepts(ticket: Ticket): Boolean = running && active === ticket

    fun finish(ticket: Ticket): Boolean {
        if (!accepts(ticket)) return false
        active = null
        return true
    }
}
