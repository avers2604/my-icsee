package myicsee.app.camera

import myicsee.app.R

internal const val STABLE_MS = 8_000L

/** The UI uses elapsedRealtime. A frozen first frame must never qualify a fallback for saving. */
internal fun steadyVideo(
    started: Long,
    lastFrame: Long,
    now: Long,
): Boolean = now - started >= STABLE_MS && lastFrame > started && now - lastFrame in 0..(STABLE_MS / 2)

/** Media3 can remain READY while only audio advances. Never time a hidden or paused output. */
internal class FrameWatchdog {
    private var since: Long? = null

    fun stale(
        now: Long,
        lastFrame: Long,
        visibleAndPlaying: Boolean,
        limit: Long,
    ): Boolean {
        if (!visibleAndPlaying) {
            since = null
            return false
        }
        val observing = since ?: now.also { since = it }
        return now - maxOf(lastFrame, observing) >= limit
    }
}

internal data class TileAttempt(
    val delayMs: Long,
    val useOriginal: Boolean,
    val compatible: Boolean,
)

/** Only the failed tile retries. Neither a single good frame nor a change of error resets the limit. */
internal class TileRecovery {
    private var attempts = 0

    fun reset() {
        attempts = 0
    }

    fun next(
        failure: Int,
        enabled: Boolean,
        lightweight: Boolean,
    ): TileAttempt? {
        if (!enabled || attempts >= RETRIES.size) return null
        val format = RecoveryBudget.formatIssue(failure)
        val timeout = failure == R.string.live_rtsp_no_frame
        val transient = RecoveryBudget.transportIssue(failure) || timeout
        if (!transient && !(lightweight && format)) return null
        // A bad substream can be discarded. A network timeout is no evidence about the codec.
        val attempt = attempts++
        return TileAttempt(
            delayMs = RETRIES[attempt],
            useOriginal = lightweight && (format || attempt > 0),
            compatible = attempt > 0 || failure == R.string.live_rtsp_first_timeout,
        )
    }

    companion object {
        private val RETRIES = longArrayOf(1_400L, 3_500L)
    }
}
