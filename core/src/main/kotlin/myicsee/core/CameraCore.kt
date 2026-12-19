package myicsee.core

private const val LOCKOUT_MS = 300_000
private const val NETWORK_COOLDOWN_MS = 10_000

enum class LoginResult { SUCCESS, REJECTED, LOCKED, NETWORK_ERROR }

internal data class LoginSnapshot(
    val active: Boolean = false,
    val denied: Boolean = false,
    val remainingMillis: Long = 0,
    val code: Int? = null,
)

/** Per-device, shared by all sessions. Supply a monotonic millisecond clock. */
class LoginGate(
    private val now: () -> Long,
) {
    private var active = false
    private var lastResult = LoginResult.SUCCESS
    private val rejected: Boolean get() = lastResult == LoginResult.REJECTED
    private var denialCode: Int? = null
    private var retryAt = Long.MIN_VALUE

    @Synchronized fun begin(): Boolean {
        if (active || rejected || now() < retryAt) return false
        active = true
        return true
    }

    fun finish(result: LoginResult) = finish(result, null)

    @Synchronized internal fun finish(
        result: LoginResult,
        code: Int?,
    ) {
        check(active) { "No active login" }
        active = false
        lastResult = result
        denialCode = if (result == LoginResult.LOCKED || rejected) code else null
        retryAt =
            when (result) {
                LoginResult.SUCCESS, LoginResult.REJECTED -> Long.MIN_VALUE
                LoginResult.LOCKED -> now() + LOCKOUT_MS
                LoginResult.NETWORK_ERROR -> now() + NETWORK_COOLDOWN_MS
            }
    }

    @Synchronized internal fun snapshot(): LoginSnapshot {
        val current = now()
        val remaining = if (current < retryAt) retryAt - current else 0L
        val denied = rejected || (lastResult == LoginResult.LOCKED && remaining > 0)
        return LoginSnapshot(active, denied, remaining, if (denied) denialCode else null)
    }

    @Synchronized internal fun needsCredentials(): Boolean = rejected

    /** Only an idle, unblocked gate may be removed by its owning registry. */
    @Synchronized internal fun canDiscard(): Boolean = !active && !rejected && now() >= retryAt

    /** Call only after explicit user credential change; never clears a lockout. */
    @Synchronized fun credentialsChanged() {
        check(!active) { "Login in progress" }
        if (rejected) {
            lastResult = LoginResult.SUCCESS
            denialCode = null
        }
    }
}

enum class Feature {
    VIDEO,
    PTZ,
    PRESETS,
    PATROL,
    AUDIO,
    TALK,
    WHITE_LIGHT,
    DAY_NIGHT,
    AUTO_TRACKING,
    HUMAN_DETECTION,
    SIREN,
    SD_ARCHIVE,
}

enum class Support { UNKNOWN, UNSUPPORTED, CONFIRMED }

class CapabilitySet(
    reported: Map<Feature, Support>,
) {
    private val values = reported.toMap()

    fun status(feature: Feature): Support = values[feature] ?: Support.UNKNOWN

    fun available(feature: Feature): Boolean = status(feature) == Support.CONFIRMED
}
