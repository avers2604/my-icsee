package myicsee.core
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

/** A bounded portion of a catalog entry on a camera-local calendar day. */
object ArchiveNavigation {
    data class Interval(val start: LocalDateTime, val end: LocalDateTime)
    data class Window(val start: LocalDateTime, val end: LocalDateTime) {
        val seconds: Int = Duration.between(start,end).seconds.toInt()
        @JvmOverloads fun interval(offset: Int, maxSeconds: Int = 60): Interval {
            require(offset in 0 until seconds && maxSeconds in 1..60)
            val from = start.plusSeconds(offset.toLong())
            return Interval(from,minOf(end,from.plusSeconds(maxSeconds.toLong())))
        }
    }
    @JvmStatic fun window(day: LocalDate, begin: LocalDateTime, end: LocalDateTime): Window? {
        if(end<=begin || Duration.between(begin,end).seconds>172800) return null
        val start = maxOf(begin,day.atStartOfDay())
        val finish = minOf(end,day.plusDays(1).atStartOfDay())
        return if(Duration.between(start,finish).seconds>=1) Window(start,finish) else null
    }
    @JvmStatic fun presentationDelayNs(ptsUs: Long, speed: Int): Long {
        require(ptsUs in 0..60_000_000L && speed in setOf(1,2,4))
        return ptsUs*1000L/speed
    }
}
