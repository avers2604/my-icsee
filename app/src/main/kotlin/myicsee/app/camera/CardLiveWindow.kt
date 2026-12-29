package myicsee.app.camera

import myicsee.core.PreviewMode

private const val SECOND_MS = 1000L

/** One explicit extension, on the same connection. Never revive an expired preview. */
internal class CardLiveWindow(
    startedAt: Long,
) {
    private var deadline = startedAt + PreviewMode.LIVE.deadlineMs
    var extended = false
        private set

    fun secondsLeft(now: Long): Int = ((deadline - now).coerceAtLeast(0) + SECOND_MS - 1).div(SECOND_MS).toInt()

    fun extend(now: Long): Long? {
        if (extended || now >= deadline) return null
        extended = true
        deadline += PreviewMode.LIVE.deadlineMs
        return deadline - now
    }
}
