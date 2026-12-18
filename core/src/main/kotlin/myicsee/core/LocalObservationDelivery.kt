package myicsee.core

/** UI-owner fence for posted inference results. Start a new epoch on every lens/view change.
 * Capture and delivery use the same monotonic clock. The UI must call current on an expiry tick
 * and clear its overlay on stop. No image, worker, view or actuator is owned here.
 */
class LocalObservationDelivery {
    private var epoch = 0L
    private var running = false
    private var lastCapture = -1L
    private var lastNow = -1L
    private var observation = PersonObservation(PersonState.UNAVAILABLE)

    fun start(newEpoch: Long) {
        require(newEpoch > epoch)
        epoch = newEpoch
        running = true
        lastCapture = -1L
        lastNow = -1L
        clear()
    }

    fun stop() {
        running = false
        clear()
    }

    /** Null means ignored delivery; it must not overwrite the current view. */
    fun accept(
        frameEpoch: Long,
        capturedMs: Long,
        nowMs: Long,
        result: PersonObservation,
    ): PersonObservation? {
        if (!running || frameEpoch != epoch) return null
        if (!advanceClock(nowMs)) return clear()
        if (capturedMs < 0 || capturedMs > nowMs) return clear()
        if (capturedMs <= lastCapture) return null
        lastCapture = capturedMs
        val valid = if (result.state == PersonState.PRESENT) result.box?.valid() == true else result.box == null
        return if (valid && nowMs - capturedMs <= MAX_AGE_MS) {
            observation = result
            observation
        } else {
            clear()
        }
    }

    fun current(nowMs: Long): PersonObservation {
        if (!running || !advanceClock(nowMs)) return clear()
        return if (lastCapture < 0 || nowMs - lastCapture > MAX_AGE_MS) clear() else observation
    }

    private fun advanceClock(nowMs: Long): Boolean {
        if (nowMs < 0 || nowMs < lastNow) return false
        lastNow = nowMs
        return true
    }

    private fun clear(): PersonObservation {
        observation = PersonObservation(PersonState.UNAVAILABLE)
        return observation
    }

    private companion object {
        const val MAX_AGE_MS = 500L
    }
}
