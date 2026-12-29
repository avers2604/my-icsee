package myicsee.core

import java.util.concurrent.atomic.AtomicReference

/** Background observation and explicit HEVC diagnostic must not overlap, including teardown.
 * Ordinary live playback remains governed by PlaybackAdmission separately.
 */
class ObservationAdmission {
    private val active = AtomicReference<Lease?>(null)

    class Lease internal constructor(
        private val gate: ObservationAdmission,
        val cameraId: String?,
    ) : AutoCloseable {
        // The worker resolves the saved host after acquiring the ID. Keep it on this lease
        // so a late update from a stopped session cannot affect the next observation.
        @Volatile var host: String? = null
            private set

        fun bindHost(value: String) {
            require(cameraId != null && value.isNotBlank())
            host = value
        }

        override fun close() {
            gate.active.compareAndSet(this, null)
        }
    }

    private fun acquire(cameraId: String?): Lease? {
        val next = Lease(this, cameraId)
        return if (active.compareAndSet(null, next)) next else null
    }

    fun tryObserve(cameraId: String): Lease? = if (ObservationPolicy.validCamera(cameraId)) acquire(cameraId) else null

    fun tryDiagnostic(): Lease? = acquire(null)

    fun activeCameraId(): String? = active.get()?.cameraId

    fun observing(
        cameraId: String?,
        host: String?,
    ): Boolean {
        val lease = active.get() ?: return false
        if (lease.cameraId == null) return false
        return lease.cameraId == cameraId || (host != null && lease.host == host)
    }

    fun isBusy(): Boolean = active.get() != null

    companion object {
        val shared = ObservationAdmission()
    }
}
