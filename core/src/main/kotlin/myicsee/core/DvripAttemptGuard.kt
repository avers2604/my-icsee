package myicsee.core

/** Shared per-host authorization gate. Any explicit denial receives a conservative cooldown. */
class DvripAttemptGuard(private val now: () -> Long) {
    private val gates = mutableMapOf<String, LoginGate>()
    @Synchronized fun begin(host: String): Boolean = gates.getOrPut(host) { LoginGate(now) }.begin()
    @Synchronized fun finish(host: String, code: Int?) {
        val result = when (code) {
            100 -> LoginResult.SUCCESS
            null -> LoginResult.NETWORK_ERROR
            else -> LoginResult.LOCKED
        }
        checkNotNull(gates[host]).finish(result)
    }
}
