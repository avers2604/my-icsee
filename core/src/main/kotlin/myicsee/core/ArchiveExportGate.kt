package myicsee.core

import java.time.Duration
import java.time.LocalDateTime

/** Conservative, video-only export: one stable format, explicit camera-local interval. */
class ArchiveExportGate(private val from: LocalDateTime, private val until: LocalDateTime) {
    sealed interface Decision {
        data object Drop : Decision
        data class Write(val ptsUs: Long) : Decision
        data object End : Decision
    }
    private data class Format(val codec:String,val width:Int,val height:Int,val fps:Int)
    private var format:Format?=null
    private var first:LocalDateTime?=null
    private var lastStamp:LocalDateTime?=null
    private var frames=0L
    private var ended=false
    val hasVideo get()=frames>0
    init { require(until>from && Duration.between(from,until)<=Duration.ofSeconds(60)) }
    fun offer(time:LocalDateTime?,key:Boolean,codec:String,width:Int,height:Int,fps:Int,changed:Boolean):Decision {
        if(ended)return Decision.End
        require(codec in setOf("video/avc","video/hevc") && width in 8..8192 && height in 8..8192 && fps in 1..31)
        if(time!=null && time>=until){ended=true;return Decision.End}
        val next=Format(codec,width,height,fps)
        val previous=format
        if(previous==null){
            if(!key||time==null||time<from)return Decision.Drop
            format=next;first=time;lastStamp=time
        }else{
            require(previous==next&&!changed){"Archive video configuration changed"}
            if(time!=null){require(time>=from&&time>=checkNotNull(lastStamp)){"Archive timestamp moved backwards"};lastStamp=time}
        }
        val pts=frames*1_000_000L/fps
        val duration=Duration.between(checkNotNull(first),until).toNanos()/1000L
        if(pts>=duration){ended=true;return Decision.End}
        frames++
        return Decision.Write(pts)
    }
}
