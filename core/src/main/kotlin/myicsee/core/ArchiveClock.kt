package myicsee.core

/** Bounded synthetic presentation clock. Camera wall-clock stamps are not decoder PTS. */
class ArchiveClock {
    private var timeUs = 0L
    private var previousFps = 0
    private var remainder = 0
    fun next(fps: Int): Long? {
        require(fps in 1..31)
        if (timeUs >= 60_000_000L) return null
        if (fps != previousFps) { remainder = 0; previousFps = fps }
        val current = timeUs
        val numerator = 1_000_000 + remainder
        timeUs += numerator / fps
        remainder = numerator % fps
        return current
    }
}
