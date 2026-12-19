package myicsee.core

private const val LOCKOUT_MS = 300_000
private const val NETWORK_COOLDOWN_MS = 10_000

enum class LoginResult { SUCCESS, REJECTED, LOCKED, NETWORK_ERROR }

/** Per-device, shared by all sessions. Supply a monotonic millisecond clock. */
class LoginGate(
    private val now: () -> Long,
) {
    private var active = false
    private var rejected = false
    private var retryAt = Long.MIN_VALUE

    @Synchronized fun begin(): Boolean {
        if (active || rejected || now() < retryAt) return false
        active = true
        return true
    }

    @Synchronized fun finish(result: LoginResult) {
        check(active) { "No active login" }
        active = false
        when (result) {
            LoginResult.SUCCESS -> retryAt = Long.MIN_VALUE
            LoginResult.REJECTED -> rejected = true
            LoginResult.LOCKED -> retryAt = now() + LOCKOUT_MS
            LoginResult.NETWORK_ERROR -> retryAt = now() + NETWORK_COOLDOWN_MS
        }
    }

    @Synchronized internal fun needsCredentials(): Boolean = rejected

    /** Only an idle, unblocked gate may be removed by its owning registry. */
    @Synchronized internal fun canDiscard(): Boolean = !active && !rejected && now() >= retryAt

    /** Call only after explicit user credential change; never clears a lockout. */
    @Synchronized fun credentialsChanged() {
        check(!active) { "Login in progress" }
        rejected = false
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
