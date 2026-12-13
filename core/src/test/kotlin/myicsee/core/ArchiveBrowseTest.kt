package myicsee.core
import java.time.LocalDate
fun main(){
    val day=LocalDate.of(2026,12,14)
    val start=day.atStartOfDay()
    val w=checkNotNull(ArchiveNavigation.window(day,start,start.plusSeconds(120)))
    check(w.interval(0,5).end==start.plusSeconds(5))
    check(w.interval(118,5).end==start.plusSeconds(120))
    check(w.interval(20).end==start.plusSeconds(80))
    check(runCatching{w.interval(0,0)}.isFailure)
    check(runCatching{w.interval(0,61)}.isFailure)
    check(runCatching{w.interval(120,5)}.isFailure)
    check(ArchiveBrowse.shift(0,-30,120)==0)
    check(ArchiveBrowse.shift(15,-30,120)==0)
    check(ArchiveBrowse.shift(20,30,120)==50)
    check(ArchiveBrowse.shift(110,30,120)==119)
    check(ArchiveBrowse.shift(0,30,1)==0)
    check(runCatching{ArchiveBrowse.shift(120,30,120)}.isFailure)
    check(runCatching{ArchiveBrowse.shift(0,1,120)}.isFailure)
    check(ArchiveBrowse.shift(86399,30,86400)==86399)
    check(ArchiveBrowse.THUMBNAIL_BYTES==8*1024*1024)
    check(ArchiveBrowse.THUMBNAIL_COUNT==8)
    println("ArchiveBrowse: 16 checks passed")
}
