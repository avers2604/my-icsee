package myicsee.core

private const val LOGIN_SUCCESS = 100
private const val MILLIS_PER_SECOND = 1_000L

/** Shared per-host authorization gate. Any explicit denial receives a conservative cooldown. */
class DvripAttemptGuard(
    now: () -> Long,
) {
    private val gates = HostLoginRegistry(now)

    enum class State { READY, ACTIVE, NETWORK_ERROR, DENIED, CAPACITY }

    data class Status(
        val state: State,
        val remainingSeconds: Int = 0,
        val code: Int? = null,
    )

    /** A point-in-time view for display. Only begin() reserves the host. */
    fun status(host: String): Status {
        val snapshot = gates.snapshot(host) ?: return Status(State.CAPACITY)
        val seconds = ((snapshot.remainingMillis + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND).toInt()
        return when {
            snapshot.active -> Status(State.ACTIVE)
            snapshot.denied -> Status(State.DENIED, seconds, snapshot.code)
            seconds > 0 -> Status(State.NETWORK_ERROR, seconds)
            else -> Status(State.READY)
        }
    }

    fun begin(host: String): Boolean = gates.begin(host)

    fun finish(
        host: String,
        code: Int?,
    ) {
        val result =
            when (code) {
                LOGIN_SUCCESS -> LoginResult.SUCCESS
                null -> LoginResult.NETWORK_ERROR
                else -> LoginResult.LOCKED
            }
        gates.finish(host, result, code)
    }
}
