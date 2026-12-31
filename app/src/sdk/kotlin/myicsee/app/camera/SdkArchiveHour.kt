package myicsee.app.camera

import myicsee.core.AlarmEvent
import myicsee.core.AlarmHistory
import myicsee.core.AlarmKind
import myicsee.core.PhoneSignal
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Camera wall-clock hour. The cursor is a request, never estimated playback progress. */
internal class SdkArchiveHour(at: LocalDateTime, ranges: List<SdkMediaRange>, val daily: Boolean = false) {
    val duration = if (daily) 86400 else SECONDS
    val start: LocalDateTime = if (daily) at.toLocalDate().atStartOfDay() else at.withMinute(0).withSecond(0).withNano(0)
    private val end = start.plusSeconds(duration.toLong())
    val intervals = ranges.filter {
        it.from >= start && it.to <= end && it.from.nano == 0 && it.to.nano == 0
    }.distinct().sortedWith(compareBy({ it.from }, { it.to }))
    val initial = second(at)

    fun second(t: LocalDateTime) = java.time.Duration.between(start, t.withNano(0)).seconds.toInt()
    fun label(offset: Int) = start.plusSeconds(offset.toLong()).format(clock)

    fun selected(offset: Int, preview: Boolean): SdkMediaRange? {
        if (offset !in 0 until duration) return null
        val from = start.plusSeconds(offset.toLong())
        // The SDK starts by time, with no file ID. Stop by the earliest matching boundary.
        val until = intervals.asSequence().filter { from >= it.from && from < it.to }
            .minOfOrNull { it.to } ?: return null
        return SdkMediaRange(from, if (preview) minOf(until, from.plusSeconds(PREVIEW)) else until)
    }

    /** Revalidate after a fresh SD query. An expired or shortened recording must not be substituted. */
    fun stillAvailable(range: SdkMediaRange): Boolean {
        if (range.from < start || range.to > end || range.from.nano != 0 || range.to.nano != 0) return false
        val current = selected(second(range.from), false) ?: return false
        return range.to <= current.to
    }

    data class Marker(val offset: Int, val kind: AlarmKind, val active: Boolean, val signal: PhoneSignal? = null)

    fun markers(events: List<AlarmEvent>, channel: Int, now: Long, zone: ZoneId): List<Marker> {
        if (channel !in 0..63) return emptyList()
        return AlarmHistory.retain(events, now).mapNotNull { event ->
            if (event.channel != channel) return@mapNotNull null
            val wall = LocalDateTime.ofInstant(Instant.ofEpochMilli(event.receivedAtMs), zone)
            if (wall < start || wall >= end) null else Marker(second(wall), event.kind, event.active, event.phone?.signal)
        }.distinct().sortedBy { it.offset }
    }

    companion object {
        const val SECONDS = 3600
        private const val PREVIEW = 10L
        private val clock = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
    }
}
