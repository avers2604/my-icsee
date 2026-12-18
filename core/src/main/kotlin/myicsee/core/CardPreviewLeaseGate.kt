package myicsee.core

import java.util.concurrent.atomic.AtomicReference

/** Holds only a token, never a view, Activity, or callback. */
class CardPreviewLeaseGate {
    private val active = AtomicReference<Lease?>(null)

    class Lease internal constructor(
        private val gate: CardPreviewLeaseGate,
    ) : AutoCloseable {
        override fun close() {
            gate.active.compareAndSet(this, null)
        }
    }

    fun tryAcquire(): Lease? {
        val next = Lease(this)
        return if (active.compareAndSet(null, next)) next else null
    }
}
