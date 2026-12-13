package myicsee.core
import java.time.*

/** A bounded user-initiated observation; no persistent credentials or automatic restart. */
object ObservationPolicy {
    const val DURATION_SECONDS=300
    private val id=Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    fun validCamera(value:String?)=value!=null&&id.matches(value)
    fun validProfile(value:String?)=value in setOf("OFF","HUMAN_ONLY","ALL")
    /** Phone receive date only, not a verified camera timestamp. */
    fun archiveDay(receivedAtMs:Long,zone:ZoneId):LocalDate? {
        if(receivedAtMs !in 0L..253402300799999L)return null
        return Instant.ofEpochMilli(receivedAtMs).atZone(zone).toLocalDate().takeIf{it.year in 1970..9999}
    }
}
