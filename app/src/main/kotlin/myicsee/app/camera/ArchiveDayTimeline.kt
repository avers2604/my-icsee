package myicsee.app.camera

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import java.time.Duration
import java.time.LocalDate
import java.util.Locale
import myicsee.app.R
import myicsee.core.ArchiveNavigation

/** Read-only vertical overview: marks only intervals actually reported in the catalog. */
internal class ArchiveDayTimeline(context:Context, day:LocalDate, entries:List<DvripArchiveCatalog.Entry>):View(context){
    private val density=resources.displayMetrics.density
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val start=day.atStartOfDay()
    private val ranges=entries.mapNotNull { ArchiveNavigation.window(day,it.begin,it.end) }.map {
        Duration.between(start,it.start).seconds.toFloat()/86400f to Duration.between(start,it.end).seconds.toFloat()/86400f
    }
    init { contentDescription=context.getString(R.string.archive_timeline_desc) }
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        val top=12*density
        val bottom=height-12*density
        if(bottom<=top)return
        val x=64*density
        val right=(width-12*density).coerceAtLeast(x+1)
        paint.color=0xff405060.toInt()
        canvas.drawRect(x,top,right,bottom,paint)
        paint.color=0xff4ea995.toInt()
        for((a,b) in ranges){
            val y=top+a*(bottom-top)
            canvas.drawRect(x,y,right,(top+b*(bottom-top)).coerceAtLeast(y+1).coerceAtMost(bottom),paint)
        }
        paint.color=0xffb5c3d0.toInt();paint.textSize=12*density
        for(hour in 0..24 step 6){
            val y=top+(bottom-top)*hour/24f
            canvas.drawText(String.format(Locale.ROOT,"%02d:00",hour),4*density,y+4*density,paint)
        }
    }
}
