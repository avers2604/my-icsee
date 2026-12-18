package myicsee.core

private const val SECONDS_PER_DAY = 86400

/** Camera-local seconds, no invented recording intervals. */
data class TimelineViewport(
    val start: Int = 0,
    val span: Int = 86400,
) {
    init {
        require(span in spans && start in 0..(SECONDS_PER_DAY - span))
    }

    fun secondAt(fraction: Double): Int {
        require(fraction.isFinite() && fraction in 0.0..1.0)
        return start + (fraction * span).toInt().coerceAtMost(span - 1)
    }

    fun zoom(direction: Int): TimelineViewport {
        require(direction in -1..1)
        val next = spans[(spans.indexOf(span) + direction).coerceIn(0, spans.lastIndex)]
        return TimelineViewport((start + span / 2 - next / 2).coerceIn(0, SECONDS_PER_DAY - next), next)
    }

    fun page(direction: Int): TimelineViewport {
        require(direction in -1..1)
        return copy(start = (start + direction * span).coerceIn(0, SECONDS_PER_DAY - span))
    }

    fun hits(
        second: Int,
        ranges: List<Pair<Int, Int>>,
    ): List<Int> {
        require(second in 0 until SECONDS_PER_DAY)
        return ranges.indices.filter { second >= ranges[it].first && second < ranges[it].second }
    }

    companion object {
        private val spans = listOf(86400, 21600, 3600)
    }
}
