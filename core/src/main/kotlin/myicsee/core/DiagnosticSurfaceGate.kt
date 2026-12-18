package myicsee.core

/** Main-thread surface/foreground admission. Cancellation retains ownership until worker release. */
class DiagnosticSurfaceGate {
    class Ticket internal constructor()

    private var foreground = false
    private var surface = false
    private var disposed = false
    private var active: Ticket? = null
    private var cancelled = false

    fun resume() {
        if (!disposed) foreground = true
    }

    fun pause() {
        foreground = false
        cancel()
    }

    fun surfaceReady() {
        if (!disposed) surface = true
    }

    fun surfaceLost() {
        surface = false
        cancel()
    }

    fun canBegin() = !disposed && foreground && surface && active == null

    val busy get() = active != null

    fun begin(): Ticket? {
        if (!canBegin()) return null
        cancelled = false
        return Ticket().also { active = it }
    }

    fun accepts(ticket: Ticket) = !disposed && foreground && surface && active === ticket && !cancelled

    fun cancel() {
        cancelled = true
    }

    fun finish(ticket: Ticket): Boolean {
        if (active !== ticket) return false
        active = null
        return true
    }

    fun dispose() {
        disposed = true
        pause()
        surfaceLost()
    }
}
