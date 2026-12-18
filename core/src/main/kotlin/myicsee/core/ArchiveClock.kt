package myicsee.core

private const val CLIP_LIMIT_US = 60_000_000L
private const val MAX_FPS = 31
private const val US_PER_SECOND = 1_000_000

/** Bounded synthetic presentation clock. Camera wall-clock stamps are not decoder PTS. */
class ArchiveClock {
    private var timeUs = 0L
    private var previousFps = 0
    private var remainder = 0

    fun next(fps: Int): Long? {
        require(fps in 1..MAX_FPS)
        if (timeUs >= CLIP_LIMIT_US) return null
        if (fps != previousFps) {
            remainder = 0
            previousFps = fps
        }
        val current = timeUs
        val numerator = US_PER_SECOND + remainder
        timeUs += numerator / fps
        remainder = numerator % fps
        return current
    }
}
