package myicsee.core

import java.util.concurrent.CancellationException

/** Owns a single worker until finish, even after pause or cancellation. */
class CameraSessionGate {
    class Lease internal constructor()

    private var foreground = false
    private var active: Lease? = null
    private var cancelled = false
    private var resource: AutoCloseable? = null

    @Synchronized fun resume() {
        foreground = true
    }

    @Synchronized fun pause() {
        foreground = false
        active?.let(::cancel)
    }

    @Synchronized fun begin(): Lease? {
        if (!foreground || active != null) return null
        cancelled = false
        return Lease().also { active = it }
    }

    @Synchronized fun isCurrent(lease: Lease): Boolean = foreground && active === lease && !cancelled

    @Synchronized fun requireCurrent(lease: Lease) {
        if (!isCurrent(lease)) throw CancellationException("Camera session ended")
    }

    /** On false the caller still owns the resource. Close must be bounded and idempotent. */
    @Synchronized fun attach(
        lease: Lease,
        client: AutoCloseable,
    ): Boolean {
        if (!isCurrent(lease) || resource != null) return false
        resource = client
        return true
    }

    @Synchronized fun closeClient(lease: Lease) {
        if (active !== lease) return
        val client = resource
        resource = null
        try {
            client?.close()
        } catch (_: Exception) {
            // best-effort socket close
        }
    }

    @Synchronized fun cancel(lease: Lease) {
        if (active !== lease) return
        cancelled = true
        closeClient(lease)
    }

    /** Serialize the final persistent mutation against pause/cancel. */
    @Synchronized fun <T> commit(
        lease: Lease,
        block: () -> T,
    ): T {
        requireCurrent(lease)
        return block()
    }

    @Synchronized fun finish(lease: Lease) {
        if (active !== lease) return
        try {
            closeClient(lease)
        } finally {
            active = null
        }
    }
}
