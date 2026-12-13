package myicsee.core
import java.time.LocalDate

/** Local catalog paging and camera-local date/selection navigation. */
object ArchiveUiPolicy {
    const val PAGE_SIZE=16
    private val firstDay=LocalDate.of(1970,1,1)
    private val lastDay=LocalDate.of(9999,12,31)
    @JvmStatic fun pages(count:Int):Int {
        require(count in 0..256)
        return maxOf(1,(count+PAGE_SIZE-1)/PAGE_SIZE)
    }
    @JvmStatic fun indices(count:Int,page:Int):IntRange {
        require(page in 0 until pages(count))
        val first=page*PAGE_SIZE
        return first until minOf(count,first+PAGE_SIZE)
    }
    @JvmStatic fun shiftDay(day:LocalDate,direction:Int):LocalDate {
        require(day in firstDay..lastDay && direction in -1..1)
        return day.plusDays(direction.toLong()).coerceIn(firstDay,lastDay)
    }
    @JvmStatic fun eventChannelMatches(event:Int?,selected:Int):Boolean =
        selected in 0..63 && (event==null||event==selected)
    fun zoom(view:TimelineViewport,direction:Int,selected:Int?):TimelineViewport {
        val next=view.zoom(direction)
        if(next.span==view.span||selected==null||selected !in view.start until view.start+view.span)return next
        return TimelineViewport((selected-next.span/2).coerceIn(0,86400-next.span),next.span)
    }
}
