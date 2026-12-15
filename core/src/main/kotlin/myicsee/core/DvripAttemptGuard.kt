package myicsee.core

/** Shared per-host authorization gate. Any explicit denial receives a conservative cooldown. */
class DvripAttemptGuard(now: () -> Long) {
    private val gates = HostLoginRegistry(now)

    fun begin(host: String): Boolean = gates.begin(host)

    fun finish(host: String, code: Int?) {
        val result = when (code) {
            100 -> LoginResult.SUCCESS
            null -> LoginResult.NETWORK_ERROR
            else -> LoginResult.LOCKED
        }
        gates.finish(host, result)
    }
}
