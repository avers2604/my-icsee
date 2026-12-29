package myicsee.app.camera

import myicsee.core.ArchiveCue
import myicsee.core.TimelineViewport
import java.time.LocalTime

/** A lookup against one already loaded, camera-local day. No additional device request. */
internal object ArchiveTimeSearch {
    private val compact = Regex("""([0-9]{2})([0-9]{2})([0-9]{2})?""")
    private val clock = Regex("""([0-9]{1,2}):([0-9]{2})(?::([0-9]{2}))?""")

    fun parse(text: String): Int? {
        val raw = text.trim()
        val match = clock.matchEntire(raw) ?: compact.matchEntire(raw) ?: return null
        val (hour, minute, second) = match.destructured
        val h = hour.toInt()
        val m = minute.toInt()
        val s = second.toIntOrNull() ?: 0
        if (h !in 0..23 || m !in 0..59 || s !in 0..59) return null
        return LocalTime.of(h, m, s).toSecondOfDay()
    }

    /** Preserve original indices, including overlaps. The second just before an exclusive end is playable. */
    fun locate(second: Int, ranges: List<Pair<Int, Int>>): List<ArchiveCue.Jump> {
        require(second in 0 until 86_400)
        val viewport = TimelineViewport()
        val day = ranges.map { (begin, end) ->
            if (begin < 0 || begin >= end || end > 86_400) 0 to 0 else begin to end
        }
        fun at(point: Int) = ArchiveCue.Jump(point, viewport.hits(point, day))
        val exact = at(second)
        if (exact.matches.isNotEmpty()) return listOf(exact)
        var before: Int? = null
        var after: Int? = null
        for ((begin, end) in day) {
            if (begin >= end) continue
            if (end <= second && (before == null || end - 1 > before)) before = end - 1
            if (begin > second && (after == null || begin < after)) after = begin
        }
        return listOfNotNull(before, after).map(::at)
    }
}
