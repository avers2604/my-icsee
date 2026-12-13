package myicsee.core
import java.time.*
fun main(){
    val id="01234567-89ab-cdef-0123-456789abcdef"
    check(ObservationPolicy.validCamera(id))
    check(!ObservationPolicy.validCamera("abc"))
    check(!ObservationPolicy.validCamera(id.uppercase()))
    check(ObservationPolicy.validProfile("OFF"))
    check(ObservationPolicy.validProfile("HUMAN_ONLY"))
    check(ObservationPolicy.validProfile("ALL"))
    check(!ObservationPolicy.validProfile("ARMED"))
    check(!ObservationPolicy.validProfile(null))
    val utc=ZoneId.of("UTC")
    val millis=Instant.parse("2026-12-13T23:59:30Z").toEpochMilli()
    check(ObservationPolicy.archiveDay(millis,utc)==LocalDate.of(2026,12,13))
    check(ObservationPolicy.archiveDay(millis,ZoneId.of("Europe/Moscow"))==LocalDate.of(2026,12,14))
    check(ObservationPolicy.archiveDay(-1,utc)==null)
    check(ObservationPolicy.archiveDay(Long.MAX_VALUE,utc)==null)
    check(ObservationPolicy.DURATION_SECONDS==300)
    println("ObservationPolicy: 13 checks passed")
}
