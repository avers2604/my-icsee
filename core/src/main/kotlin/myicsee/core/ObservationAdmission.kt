package myicsee.core

import java.util.UUID

/** Two independent hosts at most, including workers that are closing. HEVC diagnostics are exclusive. */
class ObservationAdmission {
    private val active = linkedSetOf<Lease>()

    class Lease internal constructor(
        private val gate: ObservationAdmission,
        val cameraId: String?,
        val slot: Int,
    ) : AutoCloseable {
        val token: String = UUID.randomUUID().toString()

        @Volatile var host: String? = null
            private set

        /** Only a successful bind authorizes the worker to open a connection. */
        fun bindHost(value: String): Boolean =
            synchronized(gate) {
                val eligible =
                    cameraId != null && this in gate.active && value.isNotBlank() &&
                        (host == null || host == value) && gate.active.none { it !== this && it.host == value }
                if (eligible) host = value
                eligible
            }

        override fun close() {
            synchronized(gate) { gate.active.remove(this) }
        }
    }

    @Synchronized fun canObserve(
        cameraId: String,
        host: String? = null,
    ): Boolean =
        ObservationPolicy.validCamera(cameraId) &&
            (host == null || host.isNotBlank()) &&
            active.size < MAX_CAMERAS &&
            active.none { it.cameraId == null || it.cameraId == cameraId || (host != null && it.host == host) }

    @Synchronized fun tryObserve(
        cameraId: String,
        host: String? = null,
    ): Lease? {
        if (!canObserve(cameraId, host)) return null
        val slot = (1..MAX_CAMERAS).first { n -> active.none { it.slot == n } }
        return Lease(this, cameraId, slot).also {
            active.add(it)
            if (host != null) check(it.bindHost(host))
        }
    }

    @Synchronized fun tryDiagnostic(): Lease? =
        if (active.isEmpty()) Lease(this, null, 0).also(active::add) else null

    @Synchronized fun activeCameraId(): String? = active.firstOrNull()?.cameraId

    @Synchronized fun owner(
        cameraId: String?,
        host: String?,
    ): Lease? = active.firstOrNull { it.cameraId != null && (it.cameraId == cameraId || host != null && it.host == host) }

    fun observing(
        cameraId: String?,
        host: String?,
    ): Boolean = owner(cameraId, host) != null

    @Synchronized fun isBusy(): Boolean = active.isNotEmpty()

    companion object {
        const val MAX_CAMERAS = 2
        val shared = ObservationAdmission()
    }
}
