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
                    (it.channel == null || it.channel in 0..LAST_CHANNEL) &&
                    (it.phone == null || it.phone.signal.kind == it.kind && it.active)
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

    fun mark(
        history: List<AlarmEvent>,
        target: AlarmEvent,
        reviewed: Boolean,
    ): List<AlarmEvent> =
        history.map { event ->
            if (event.receivedAtMs == target.receivedAtMs && event.kind == target.kind &&
                event.channel == target.channel && event.active == target.active && event.phone == target.phone
            ) event.copy(reviewed = reviewed) else event
        }

    fun encode(
        events: List<AlarmEvent>,
        now: Long,
    ): String =
        retain(events, now).joinToString("\n") {
            val tag = it.phone?.let { source -> "AI:${source.signal.name}:${source.lens}" } ?: it.kind.name
            val row = listOf(it.receivedAtMs, it.channel ?: -1, tag, if (it.active) 1 else 0).joinToString("|")
            if (it.reviewed) "$row|1" else row
        }

    private fun origin(tag: String): PhoneOrigin? {
        val fields = tag.split(':')
        if (fields.size != 3 || fields.first() != "AI") return null
        val signal = PhoneSignal.entries.find { it.name == fields[1] } ?: return null
        val lens = when (fields[2]) {
            "0" -> 0
            "1" -> 1
            else -> return null
        }
        return PhoneOrigin(signal, lens)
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
                    val reviewed = p.size == FIELD_COUNT + 1 && p.last() == "1"
                    if (p.size != FIELD_COUNT && !reviewed) return@mapNotNull null
                    val time = p[0].toLongOrNull() ?: return@mapNotNull null
                    val channel = p[1].toIntOrNull() ?: return@mapNotNull null
                    if (channel !in -1..LAST_CHANNEL) return@mapNotNull null
                    val phone = origin(p[2])
                    val kind = phone?.signal?.kind ?: AlarmKind.entries.find { it.name == p[2] } ?: return@mapNotNull null
                    val active =
                        when (p[ACTIVE_INDEX]) {
                            "1" -> true
                            "0" -> false
                            else -> return@mapNotNull null
                        }
                    AlarmEvent(channel.takeIf { it >= 0 }, kind, active, time, reviewed, phone)
                }.toList(),
            now,
        )
    }
}
