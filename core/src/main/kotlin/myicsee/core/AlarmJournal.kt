package myicsee.core
import java.util.ArrayDeque

private const val LAST_CHANNEL = 63
private const val MAX_KEYS = 256
private const val REPEAT_WINDOW_MS = 30000

enum class AlarmKind { HUMAN, MOTION, OTHER }

enum class AlarmPolicy {
    OFF,
    HUMAN_ONLY,
    ALL,
    ;

    fun allows(kind: AlarmKind) = this == ALL || (this == HUMAN_ONLY && kind == AlarmKind.HUMAN)
}

/** Detector source and stream lens are separate from the recorder's channel numbering. */
enum class PhoneSignal(val kind: AlarmKind) {
    PERSON(AlarmKind.HUMAN),
    CROSSING(AlarmKind.HUMAN),
    DWELL(AlarmKind.HUMAN),
    ANIMAL(AlarmKind.OTHER),
    VEHICLE(AlarmKind.OTHER),
    UNATTENDED_BAG(AlarmKind.OTHER),
}

data class PhoneOrigin(val signal: PhoneSignal, val lens: Int) {
    init {
        require(lens in 0..1)
    }
}

data class AlarmEvent @JvmOverloads constructor(
    val channel: Int?,
    val kind: AlarmKind,
    val active: Boolean,
    val receivedAtMs: Long,
    val reviewed: Boolean = false,
    val phone: PhoneOrigin? = null,
)

/** Bounded session-local journal. Unknown channels are never inferred from ONVIF. */
class AlarmJournal(
    private val limit: Int = 128,
) {
    private data class Key(
        val channel: Int?,
        val code: String?,
    )

    private data class Seen(
        val active: Boolean,
        val elapsed: Long,
    )

    private val seen = LinkedHashMap<Key, Seen>()
    private val entries = ArrayDeque<AlarmEvent>()

    init {
        require(limit in 1..MAX_KEYS)
    }

    private fun Seen.repeat(
        activeNow: Boolean,
        time: Long,
    ) = time < elapsed || active == activeNow && time - elapsed < REPEAT_WINDOW_MS

    private fun kind(code: String?) =
        when (code) {
            "HumanDetect" -> AlarmKind.HUMAN
            "VideoMotion", "MotionDetect" -> AlarmKind.MOTION
            else -> AlarmKind.OTHER
        }

    @Synchronized fun record(
        channel: Int?,
        code: String?,
        status: String,
        elapsedMs: Long,
        receivedAtMs: Long,
    ): AlarmEvent? {
        if (channel != null && channel !in 0..LAST_CHANNEL) return null
        if (elapsedMs < 0 || receivedAtMs < 0) return null
        if (code != null && !code.matches(Regex("[A-Za-z0-9_.-]{1,64}"))) return null
        val active =
            when (status) {
                "Start" -> true
                "Stop" -> false
                else -> return null
            }
        return append(Key(channel, code), active, elapsedMs, receivedAtMs)
    }

    private fun append(
        key: Key,
        active: Boolean,
        elapsedMs: Long,
        receivedAtMs: Long,
    ): AlarmEvent? {
        if (seen[key]?.repeat(active, elapsedMs) == true) return null
        seen.remove(key)
        seen[key] = Seen(active, elapsedMs)
        while (seen.size > MAX_KEYS) seen.remove(seen.keys.first())
        val event = AlarmEvent(key.channel, kind(key.code), active, receivedAtMs)
        entries.addFirst(event)
        while (entries.size > limit) entries.removeLast()
        return event
    }

    @Synchronized fun snapshot(): List<AlarmEvent> = entries.toList()
}
