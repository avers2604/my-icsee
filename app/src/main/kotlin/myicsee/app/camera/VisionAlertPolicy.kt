package myicsee.app.camera

import myicsee.core.PersonState

private const val REARM_MS = 2_000L
private const val MAX_SAMPLE_GAP_MS = 500L
private const val ALERT_DELAY_MS = 90_000L

/** One notification per occupancy, rearmed only by continuous, fresh empty observations. */
internal class VisionAlertPolicy {
    private var armed = true
    private var quietSince = -1L
    private var previous = -1L
    private var next = 0L

    fun accept(state: PersonState, captured: Long, now: Long): Boolean {
        if (captured < 0 || captured <= previous || now < captured || now - captured > MAX_SAMPLE_GAP_MS) {
            quietSince = -1L
            return false
        }
        if (captured - previous > MAX_SAMPLE_GAP_MS) quietSince = -1L
        previous = captured
        if (state == PersonState.ABSENT) {
            if (quietSince < 0) quietSince = captured
            if (captured - quietSince >= REARM_MS) armed = true
            return false
        }
        quietSince = -1L
        if (!armed || state != PersonState.PRESENT) return false
        // Suppress a new arrival during the cooldown rather than queueing an old notification.
        armed = false
        if (now < next) return false
        next = now + ALERT_DELAY_MS
        return true
    }
}
