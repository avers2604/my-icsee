package myicsee.app.camera

import java.time.Duration
import java.time.LocalDateTime

/** Half-open time windows. A scale change keeps the selected camera time even at midnight. */
internal class ArchiveScale(val total: Int, initial: Int) {
    init { require(total in listOf(3600, 86400) && initial in 0 until total) }
    var start = 0
        private set
    var span = total
        private set
    var cursor = initial
        private set
    val relative get() = cursor - start
    fun select(second: Int) {
        cursor = second.coerceIn(0, total - 1)
        if (relative !in 0 until span) center(span)
    }
    fun center(seconds: Int) {
        require(seconds in 1..total)
        span = seconds
        start = (cursor - seconds / 2).coerceIn(0, total - seconds)
    }
    fun move(direction: Int) {
        require(direction == -1 || direction == 1)
        val offset = relative
        start = (start + span * direction).coerceIn(0, total - span)
        cursor = start + offset
    }
}

internal data class ArchiveExcerpt(val original: SdkMediaRange, val start: LocalDateTime, val end: LocalDateTime) {
    init {
        require(start >= original.from && end <= original.to && start.nano == 0 && end.nano == 0)
        require(Duration.between(start, end).seconds in 1..300)
        require(Duration.between(original.from, original.to).seconds in 1..86400)
    }
    val startUs get() = Duration.between(original.from, start).seconds * 1_000_000L
    val endUs get() = Duration.between(original.from, end).seconds * 1_000_000L
    fun contains(time: Long) = time >= startUs && time < endUs
}
