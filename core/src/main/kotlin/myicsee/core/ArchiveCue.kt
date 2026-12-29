package myicsee.core

import java.time.LocalDate
import java.time.LocalDateTime

/** A prompt based on the receiving phone's clock, never a camera timestamp or evidence of a recording. */
class ArchiveCue(
    val start: LocalDateTime,
) {
    val event: LocalDateTime = start.plusSeconds(ObservationPolicy.PRE_ROLL_SECONDS)

    data class Jump(
        val second: Int,
        val matches: List<Int>,
    )

    fun secondOn(day: LocalDate): Int? =
        when (day) {
            start.toLocalDate() -> start.toLocalTime().toSecondOfDay()
            event.toLocalDate() -> 0
            else -> null
        }

    /** Prefer the entire lead-in. If it is missing, keep the first available frame up to the event. */
    fun locate(
        day: LocalDate,
        ranges: List<Pair<Int, Int>>,
    ): Jump? {
        val begin = secondOn(day) ?: return null
        val last = if (event.toLocalDate() == day) event.toLocalTime().toSecondOfDay() else LAST_SECOND
        val timeline = TimelineViewport()
        // Avoid opening a recording that ends just before the event when another one contains it.
        val covering = timeline.hits(last, ranges)
        for (second in begin..last) {
            val hits = timeline.hits(second, ranges).filter { covering.isEmpty() || it in covering }
            if (hits.isNotEmpty()) return Jump(second, hits)
        }
        return Jump(begin, emptyList())
    }

    /** Correction is camera clock minus phone clock, supplied by the user for this request only. */
    fun corrected(seconds: Long): ArchiveCue? {
        if (seconds !in -MAX_CORRECTION..MAX_CORRECTION) return null
        val shifted = start.plusSeconds(seconds)
        return shifted.takeIf { it.year in 1970..9999 && it.plusSeconds(ObservationPolicy.PRE_ROLL_SECONDS).year <= 9999 }
            ?.let(::ArchiveCue)
    }

    private companion object {
        const val MAX_CORRECTION = 86_400L
        const val LAST_SECOND = 86399
    }
}
