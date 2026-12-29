package myicsee.app.camera

import android.os.SystemClock
import myicsee.core.HostLoginRegistry
import myicsee.core.LoginResult

/** One explicit viewer per serial. An SDK denial must never trigger automatic retries. */
internal class CloudLogin(
    clock: () -> Long,
) {
    private val slots = HostLoginRegistry(clock)

    fun begin(serial: String): Attempt? = if (slots.begin(serial)) Attempt(serial) else null

    inner class Attempt(
        private val serial: String,
    ) {
        private var closed = false

        fun end(denied: Boolean) {
            if (closed) return
            closed = true
            slots.finish(serial, if (denied) LoginResult.LOCKED else LoginResult.SUCCESS)
        }
    }

    companion object {
        val shared = CloudLogin(SystemClock::elapsedRealtime)
    }
}
