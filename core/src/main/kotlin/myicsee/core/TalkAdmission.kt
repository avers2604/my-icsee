package myicsee.core

import java.util.concurrent.atomic.AtomicReference

/** Process-wide microphone session ownership, retained until the worker finishes cleanup. */
class TalkAdmission {
    private val active = AtomicReference<Lease?>(null)

    class Lease internal constructor(
        private val owner: TalkAdmission,
    ) : AutoCloseable {
        override fun close() {
            owner.active.compareAndSet(this, null)
        }
    }

    fun tryAcquire(): Lease? {
        val next = Lease(this)
        return if (active.compareAndSet(null, next)) next else null
    }

    companion object {
        @JvmField val shared = TalkAdmission()
    }
}
