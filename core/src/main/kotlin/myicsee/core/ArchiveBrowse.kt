package myicsee.core

private const val SECONDS_PER_DAY = 86400
private const val STEP_SECONDS = 30

/** Explicit fragment navigation and bounded, on-demand archive thumbnails. */
object ArchiveBrowse {
    const val MAX_EXPORT_SECONDS = 60

    fun exportDuration(
        seconds: Int,
        start: Int,
        duration: Int,
    ): Int {
        require(seconds in 1..SECONDS_PER_DAY && start in 0 until seconds)
        return duration.coerceIn(1, minOf(MAX_EXPORT_SECONDS, seconds - start))
    }

    const val THUMBNAIL_SECONDS = 5
    const val THUMBNAIL_BYTES = 8 * 1024 * 1024
    const val THUMBNAIL_COUNT = 8
    const val THUMBNAIL_ALLOCATION_BYTES = 512 * 1024

    @JvmStatic fun shift(
        offset: Int,
        delta: Int,
        seconds: Int,
    ): Int {
        require(
            seconds in 1..SECONDS_PER_DAY && offset in 0 until seconds && delta in setOf(-STEP_SECONDS, STEP_SECONDS),
        )
        return (offset + delta).coerceIn(0, seconds - 1)
    }
}
