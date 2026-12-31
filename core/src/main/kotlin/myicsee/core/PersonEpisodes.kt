package myicsee.core

/**
 * One instance per camera observation session. Only explicit HumanDetect events can
 * trigger a person notification. A preceding motion alarm must never mask a person.
 */
class CameraAlertFilter {
    private val lastPerson = mutableMapOf<Int?, Long>()
    private var lastOther = -ALERT_GAP_MS

    fun admit(
        event: AlarmEvent,
        policy: AlarmPolicy,
        nowMs: Long,
    ): Boolean {
        val validChannel = event.channel == null || event.channel in 0..LAST_CHANNEL
        if (event.phone != null || !validChannel || nowMs < 0 || !policy.allows(event.kind)) return false
        return when {
            event.kind == AlarmKind.HUMAN -> person(event, nowMs)
            !event.active || nowMs - lastOther < ALERT_GAP_MS -> false
            else -> {
                lastOther = nowMs
                true
            }
        }
    }

    private fun person(
        event: AlarmEvent,
        nowMs: Long,
    ): Boolean {
        val channel = event.channel
        val last = lastPerson[channel]
        val allow = event.active && (last == null || nowMs - last >= REPEAT_PERSON_MS)
        if (allow) {
            lastOther = nowMs
            lastPerson[channel] = nowMs
        } else if (!event.active && last != null && nowMs >= last) {
            lastPerson[channel] = minOf(last, nowMs - REPEAT_PERSON_MS + ALERT_GAP_MS)
        }
        return allow
    }

    private companion object {
        const val LAST_CHANNEL = 63
        const val ALERT_GAP_MS = 5_000L
        const val REPEAT_PERSON_MS = 90_000L
    }
}

/** Summaries of local receive times. No inferred identity or duration when the end is missing. */
data class PersonEpisode(
    val start: AlarmEvent,
    val endMs: Long?,
    val reports: Int,
)

object PersonEpisodes {
    private const val NEXT_REPORT_MS = 90_000L
    private const val MAX_OPEN_MS = 300_000L
    private const val BRIDGE_MS = 5_000L

    private class Span(
        val first: AlarmEvent,
    ) {
        var last = first.receivedAtMs
        var end: Long? = null
        var reports = 1

        fun append(event: AlarmEvent): Boolean {
            val gap = event.receivedAtMs - last
            val window = if (end == null) NEXT_REPORT_MS else BRIDGE_MS
            val accepted = if (event.active) gap <= window else end == null && gap <= MAX_OPEN_MS
            if (accepted) {
                last = event.receivedAtMs
                end = last.takeUnless { event.active }
                if (event.active) reports++
            }
            return accepted
        }
    }

    /** Caller passes the bounded journal of exactly one camera. Unknown channels stay separate. */
    fun summarize(history: List<AlarmEvent>): List<PersonEpisode> {
        val current = mutableMapOf<Int?, Span>()
        val spans = mutableListOf<Span>()
        history
            .asSequence()
            .filter { it.kind == AlarmKind.HUMAN && it.receivedAtMs >= 0 }
            .sortedBy { it.receivedAtMs }
            .forEach { event ->
                // Single-shot observations never start or close a camera's episode.
                if (event.phone != null) {
                    if (event.active) spans.add(Span(event))
                    return@forEach
                }
                val accepted = current[event.channel]?.append(event) == true
                if (!accepted && event.active) {
                    val span = Span(event)
                    current[event.channel] = span
                    spans.add(span)
                }
            }
        return spans.asReversed().map { PersonEpisode(it.first, it.end, it.reports) }
    }
}
