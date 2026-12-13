package myicsee.app.camera

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.Toast
import java.time.Duration
import java.time.LocalDate
import java.util.Locale
import myicsee.app.R
import myicsee.core.ArchiveNavigation
import myicsee.core.ArchiveUiPolicy
import myicsee.core.TimelineViewport

/** Zoomable day overview. Tap a reported interval; list remains accessible alternative. */
internal class ArchiveDayTimeline(context:Context, day:LocalDate, entries:List<DvripArchiveCatalog.Entry>):View(context){
    fun interface Selection { fun selected(indices:IntArray,second:Int) }
    private val density=resources.displayMetrics.density
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val start=day.atStartOfDay()
    private val ranges=entries.map { entry ->
        ArchiveNavigation.window(day,entry.begin,entry.end)?.let {
            Duration.between(start,it.start).seconds.toInt() to Duration.between(start,it.end).seconds.toInt()
        } ?: (0 to 0)
    }
    private var viewport=TimelineViewport()
    private var selection:Selection?=null
    private var selectedSecond:Int?=null
    private var downX=0f
    private var downY=0f
    private var dragged=false
    private val slop=ViewConfiguration.get(context).scaledTouchSlop
    init { contentDescription=context.getString(R.string.archive_timeline_desc) }
    fun setSelection(listener:Selection){selection=listener;isClickable=true;isFocusable=true}
    fun zoom(direction:Int){viewport=ArchiveUiPolicy.zoom(viewport,direction,selectedSecond);invalidate()}
    fun page(direction:Int){viewport=viewport.page(direction);invalidate()}
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        val top=12*density
        val bottom=height-12*density
        if(bottom<=top)return
        val x=64*density
        val right=(width-12*density).coerceAtLeast(x+1)
        fun y(second:Int)=top+(bottom-top)*(second-viewport.start)/viewport.span.toFloat()
        paint.color=0xff405060.toInt()
        canvas.drawRect(x,top,right,bottom,paint)
        paint.color=0xff4ea995.toInt()
        val end=viewport.start+viewport.span
        for((a,b) in ranges){
            val lo=maxOf(a,viewport.start);val hi=minOf(b,end)
            if(hi<=lo)continue
            val startY=y(lo)
            canvas.drawRect(x,startY,right,y(hi).coerceAtLeast(startY+1).coerceAtMost(bottom),paint)
        }
        paint.color=0xffb5c3d0.toInt();paint.textSize=12*density
        for(i in 0..4){
            val second=viewport.start+viewport.span*i/4
            canvas.drawText(String.format(Locale.ROOT,"%02d:%02d",second/3600,(second/60)%60),4*density,y(second)+4*density,paint)
        }
        selectedSecond?.takeIf{it>=viewport.start&&it<end}?.let {
            paint.color=0xffffbf72.toInt();paint.strokeWidth=2*density
            canvas.drawLine(x,y(it),right,y(it),paint)
            paint.textSize=12*density
            val label=String.format(Locale.ROOT,"%02d:%02d:%02d",it/3600,it/60%60,it%60)
            canvas.drawText(label,x+4*density,(y(it)-4*density).coerceAtLeast(top+12*density),paint)
        }
    }
    override fun onTouchEvent(event:MotionEvent):Boolean{
        if(selection==null)return super.onTouchEvent(event)
        when(event.actionMasked){
            MotionEvent.ACTION_DOWN->{downX=event.x;downY=event.y;dragged=false;return true}
            MotionEvent.ACTION_MOVE->{if(kotlin.math.abs(event.x-downX)>slop||kotlin.math.abs(event.y-downY)>slop)dragged=true;return true}
            MotionEvent.ACTION_CANCEL->{dragged=true;return true}
            MotionEvent.ACTION_UP->{
                if(!dragged&&event.x>=64*density&&height>24*density){
                    val f=((event.y-12*density)/(height-24*density)).toDouble().coerceIn(0.0,1.0)
                    val second=viewport.secondAt(f)
                    val hits=viewport.hits(second,ranges)
                    selectedSecond=second;invalidate();performClick()
                    if(hits.isEmpty())Toast.makeText(context,R.string.archive_timeline_gap,Toast.LENGTH_SHORT).show()
                    else selection?.selected(hits.toIntArray(),second)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }
    override fun performClick():Boolean{super.performClick();return true}
}
