package myicsee.core

import java.util.concurrent.atomic.AtomicReference

enum class PlaybackKind { CARD, FULLSCREEN, ARCHIVE, HEVC_DIAGNOSTIC }

/** One playback owner at a time; fullscreen may manage its existing two lenses internally.
 * Token is retained until decoder/socket worker cleanup. No Activity or callback stored.
 */
class PlaybackAdmission {
    private val active = AtomicReference<Lease?>(null)

    class Lease internal constructor(
        private val gate: PlaybackAdmission,
        val kind: PlaybackKind,
    ) : AutoCloseable {
        override fun close() {
            gate.active.compareAndSet(this, null)
        }
    }

    fun tryAcquire(kind: PlaybackKind): Lease? {
        val next = Lease(this, kind)
        return if (active.compareAndSet(null, next)) next else null
    }

    fun current(): PlaybackKind? = active.get()?.kind

    companion object {
        @JvmField val shared = PlaybackAdmission()
    }
}
