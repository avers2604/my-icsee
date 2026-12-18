package myicsee.core

private const val ACTIVE_INDEX = 3
private const val FIELD_COUNT = 4
private const val LAST_CHANNEL = 63

/** Local receive-time metadata only. Null channel is preserved, not inferred. */
object AlarmHistory {
    const val AGE = 7L * 24 * 60 * 60 * 1000
    const val LIMIT = 256
    private const val MAX_CHARS = 16384

    fun retain(
        events: List<AlarmEvent>,
        now: Long,
    ): List<AlarmEvent> =
        events
            .asSequence()
            .filter {
                it.receivedAtMs in maxOf(0L, now - AGE)..now &&
                    (it.channel == null || it.channel in 0..LAST_CHANNEL)
            }.sortedByDescending { it.receivedAtMs }
            .take(LIMIT)
            .toList()

    fun filter(
        events: List<AlarmEvent>,
        kind: AlarmKind?,
        channel: Int?,
    ): List<AlarmEvent> =
        events.filter {
            (kind == null || it.kind == kind) &&
                (channel == null || channel == -1 && it.channel == null || channel == it.channel)
        }

    fun encode(
        events: List<AlarmEvent>,
        now: Long,
    ): String =
        retain(events, now).joinToString("\n") {
            listOf(it.receivedAtMs, it.channel ?: -1, it.kind.name, if (it.active) 1 else 0).joinToString("|")
        }

    fun decode(
        raw: String,
        now: Long,
    ): List<AlarmEvent> {
        if (raw.length > MAX_CHARS) return emptyList()
        return retain(
            raw
                .lineSequence()
                .take(LIMIT)
                .mapNotNull { line ->
                    val p = line.split('|')
                    if (p.size != FIELD_COUNT) return@mapNotNull null
                    val time = p[0].toLongOrNull() ?: return@mapNotNull null
                    val channel = p[1].toIntOrNull() ?: return@mapNotNull null
                    if (channel !in -1..LAST_CHANNEL) return@mapNotNull null
                    val kind = AlarmKind.entries.find { it.name == p[2] } ?: return@mapNotNull null
                    val active =
                        when (p[ACTIVE_INDEX]) {
                            "1" -> true
                            "0" -> false
                            else -> return@mapNotNull null
                        }
                    AlarmEvent(channel.takeIf { it >= 0 }, kind, active, time)
                }.toList(),
            now,
        )
    }
}
