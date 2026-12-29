package myicsee.core
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

private const val FIRST_YEAR = 1970
private const val LAST_YEAR = 9999
private const val MAX_EPOCH_MS = 253402300799999L

/** A bounded user-initiated observation; no persistent credentials or automatic restart. */
object ObservationPolicy {
    const val DURATION_SECONDS = 300
    const val MAX_DURATION_SECONDS = 3600
    const val HEARTBEAT_SECONDS = 5
    const val MAX_ALARM_SEQUENCE = 1 + MAX_DURATION_SECONDS / HEARTBEAT_SECONDS
    val durations = listOf(30, 120, DURATION_SECONDS, 1800, MAX_DURATION_SECONDS)
    const val PRE_ROLL_SECONDS = 10L
    const val MUTE_MILLIS = 3_600_000L

    fun muted(until: Long, now: Long) = now >= 0 && until > now && until - now <= MUTE_MILLIS

    /** Shift the instant first, then derive both parts from one local clock reading (DST and midnight). */
    fun archiveStart(
        receivedAtMs: Long,
        zone: ZoneId,
    ): LocalDateTime? {
        if (archiveDay(receivedAtMs, zone) == null) return null
        return Instant.ofEpochMilli(receivedAtMs).minusSeconds(PRE_ROLL_SECONDS)
            .atZone(zone).toLocalDateTime().withNano(0)
            .takeIf { it.year in FIRST_YEAR..LAST_YEAR }
    }

    private val id = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    fun validCamera(value: String?) = value != null && id.matches(value)

    fun validProfile(value: String?) = value in setOf("OFF", "HUMAN_ONLY", "ALL")

    /** Phone receive date only, not a verified camera timestamp. */
    fun archiveDay(
        receivedAtMs: Long,
        zone: ZoneId,
    ): LocalDate? {
        if (receivedAtMs !in 0L..MAX_EPOCH_MS) return null
        return Instant
            .ofEpochMilli(receivedAtMs)
            .atZone(zone)
            .toLocalDate()
            .takeIf { it.year in FIRST_YEAR..LAST_YEAR }
    }
}
