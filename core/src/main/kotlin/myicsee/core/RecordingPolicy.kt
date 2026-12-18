package myicsee.core

private const val END_HOUR = 4
private const val END_MINUTE = 5
private const val END_SECOND = 6
private const val HOURS_PER_DAY = 24
private const val LAST_HOUR = 23
private const val LAST_MINUTE = 59
private const val MAX_TRACKS = 32
private const val SECONDS_PER_HOUR = 3600
private const val SECONDS_PER_MINUTE = 60
private const val START_SECOND = 3

/** Strict observed recording modes, time sections, and bounded local patrol selection. */
object RecordingPolicy {
    private val modes = listOf("ConfigRecord", "ManualRecord", "ClosedRecord")

    @JvmStatic fun mode(raw: Any?): Int? = modes.indexOf(raw).takeIf { it >= 0 }

    @JvmStatic fun wireMode(value: Int): String? = modes.getOrNull(value)

    data class Section(
        val enabled: Boolean,
        val start: Int,
        val end: Int,
    )

    private val pattern = Regex("([01]) ([0-9]{2}):([0-9]{2}):([0-9]{2})-([0-9]{2}):([0-9]{2}):([0-9]{2})")

    private fun seconds(
        h: Int,
        m: Int,
        s: Int,
        end: Boolean,
    ): Int? {
        val midnight = h == HOURS_PER_DAY && m == 0 && s == 0
        if (end && midnight) return HOURS_PER_DAY * SECONDS_PER_HOUR
        val valid = h in 0..LAST_HOUR && m in 0..LAST_MINUTE && s in 0..LAST_MINUTE
        return if (valid) h * SECONDS_PER_HOUR + m * SECONDS_PER_MINUTE + s else null
    }

    @JvmStatic fun section(raw: Any?): Section? {
        if (raw !is String) return null
        val m = pattern.matchEntire(raw) ?: return null
        return interval(m.groupValues.drop(1).map { it.toInt() })
    }

    private fun interval(n: List<Int>): Section? {
        val a = seconds(n[1], n[2], n[START_SECOND], false) ?: return null
        val b = seconds(n[END_HOUR], n[END_MINUTE], n[END_SECOND], true) ?: return null
        val enabled = n[0] == 1
        return if (b < a || enabled && b == a) null else Section(enabled, a, b)
    }

    @JvmStatic fun validPatrol(
        indices: IntArray,
        count: Int,
    ): Boolean =
        count in 2..MAX_TRACKS &&
            indices.size in 2..END_HOUR &&
            indices.all { it in 0 until count } &&
            indices.distinct().size == indices.size
}
