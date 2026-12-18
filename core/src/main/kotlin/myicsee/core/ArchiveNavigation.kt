package myicsee.core
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

private const val MAX_CLIP_US = 60_000_000L
private const val MAX_PLAY_SECONDS = 60
private const val MAX_RECORD_SECONDS = 172800
private const val MAX_SPEED = 4
private const val NS_PER_US = 1000L

/** A bounded portion of a catalog entry on a camera-local calendar day. */
object ArchiveNavigation {
    data class Interval(
        val start: LocalDateTime,
        val end: LocalDateTime,
    )

    data class Window(
        val start: LocalDateTime,
        val end: LocalDateTime,
    ) {
        val seconds: Int = Duration.between(start, end).seconds.toInt()

        @JvmOverloads fun interval(
            offset: Int,
            maxSeconds: Int = 60,
        ): Interval {
            require(offset in 0 until seconds && maxSeconds in 1..MAX_PLAY_SECONDS)
            val from = start.plusSeconds(offset.toLong())
            return Interval(from, minOf(end, from.plusSeconds(maxSeconds.toLong())))
        }
    }

    @JvmStatic fun window(
        day: LocalDate,
        begin: LocalDateTime,
        end: LocalDateTime,
    ): Window? {
        if (end <= begin || Duration.between(begin, end).seconds > MAX_RECORD_SECONDS) return null
        val start = maxOf(begin, day.atStartOfDay())
        val finish = minOf(end, day.plusDays(1).atStartOfDay())
        return if (Duration.between(start, finish).seconds >= 1) Window(start, finish) else null
    }

    @JvmStatic fun presentationDelayNs(
        ptsUs: Long,
        speed: Int,
    ): Long {
        require(ptsUs in 0..MAX_CLIP_US && speed in setOf(1, 2, MAX_SPEED))
        return ptsUs * NS_PER_US / speed
    }
}
