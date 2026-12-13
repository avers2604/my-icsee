package myicsee.core
import java.time.LocalDate
fun main() {
    val day=LocalDate.of(2026,12,13)
    val midnight=day.atStartOfDay()
    val a=ArchiveNavigation.window(day,midnight.minusMinutes(2),midnight.plusMinutes(5))!!
    check(a.start==midnight)
    check(a.seconds==300)
    check(a.interval(0).end==midnight.plusSeconds(60))
    check(a.interval(290).end==midnight.plusMinutes(5))
    check(a.interval(290).start==midnight.plusSeconds(290))
    check(runCatching{a.interval(300)}.isFailure)
    check(runCatching{a.interval(-1)}.isFailure)
    check(ArchiveNavigation.window(day,midnight.minusDays(1),midnight)==null)
    val b=ArchiveNavigation.window(day,midnight.plusHours(23),midnight.plusDays(1).plusHours(1))!!
    check(b.seconds==3600 && b.end==midnight.plusDays(1))
    check(ArchiveNavigation.presentationDelayNs(1_000_000,1)==1_000_000_000L)
    check(ArchiveNavigation.presentationDelayNs(1_000_000,2)==500_000_000L)
    check(ArchiveNavigation.presentationDelayNs(1_000_000,4)==250_000_000L)
    check(runCatching{ArchiveNavigation.presentationDelayNs(1,3)}.isFailure)
    check(runCatching{ArchiveNavigation.presentationDelayNs(-1,1)}.isFailure)
    println("ArchiveNavigation: 14 checks passed")
}
