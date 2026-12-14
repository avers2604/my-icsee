package myicsee.core

/** RTCP SR timing fields only. Other compound members are checked for framing, not interpreted. */
class RtcpSenderReport private constructor(val ssrc:Long,val seconds:Long,val fraction:Long,val rtp:Long){
    companion object {
        fun parse(bytes:ByteArray,expectedSsrc:Long):RtcpSenderReport? {
            if(bytes.size !in 28..65535 || expectedSsrc !in 0..0xffffffffL)return null
            fun u(i:Int)=bytes[i].toInt() and 255
            fun u32(i:Int)=(0..3).fold(0L){n,j->(n shl 8) or u(i+j).toLong()}
            var pos=0;var count=0;var found:RtcpSenderReport?=null
            while(pos<bytes.size){
                if(bytes.size-pos<4 || ++count>64 || u(pos) ushr 6!=2)return null
                val size=4*(1+((u(pos+2) shl 8) or u(pos+3)))
                if(size>bytes.size-pos)return null
                val padded=u(pos) and 32!=0
                val padding=if(padded)u(pos+size-1) else 0
                if(padded && (pos+size!=bytes.size || padding !in 1..size-4))return null
                val body=size-padding
                if(u(pos+1)==200){
                    if(body!=28+24*(u(pos) and 31))return null
                    val source=u32(pos+4)
                    if(source==expectedSsrc){
                        if(found!=null)return null
                        found=RtcpSenderReport(source,u32(pos+8),u32(pos+12),u32(pos+16))
                    }
                }
                pos+=size
            }
            return found
        }
    }
}

/** Capture-time difference only: no wall clock, playout scheduling or trust in sender time. */
object RtcpAvClock {
    private fun delta(a:Long,b:Long)=((a-b+0x80000000L) and 0xffffffffL)-0x80000000L
    fun audioMinusVideoUs(video:RtcpSenderReport,audio:RtcpSenderReport,videoRtp:Long,audioRtp:Long):Long? {
        if(videoRtp !in 0..0xffffffffL || audioRtp !in 0..0xffffffffL)return null
        val seconds=delta(audio.seconds,video.seconds)
        val v=delta(videoRtp,video.rtp);val a=delta(audioRtp,audio.rtp)
        if(seconds !in -10L..10L || v !in -2700000L..2700000L || a !in -240000L..240000L)return null
        val offset=seconds*1000000L+(audio.fraction-video.fraction)*1000000L/0x100000000L+a*125L-v*1000000L/90000L
        return offset.takeIf{it in -10000000L..10000000L}
    }
}

enum class KeepAliveAction { WAIT, SEND, EXPIRED }
/** One outstanding keepalive. All times are monotonic milliseconds, supplied by owner. */
class RtspKeepAlive(timeoutSeconds:Int,startedMs:Long){
    init{require(timeoutSeconds in 1..3600 && startedMs>=0)}
    private val timeout=timeoutSeconds*1000L
    private val interval=minOf(15000L,timeout/2)
    private val responseTimeout=minOf(2500L,timeout/2)
    private var lastRequest=startedMs;private var pending:Long?=null;private var expired=false
    fun action(now:Long):KeepAliveAction {
        if(expired || now<lastRequest || now-lastRequest>=timeout || pending?.let{now<it || now-it>=responseTimeout}==true){expired=true;return KeepAliveAction.EXPIRED}
        return if(pending==null && now-lastRequest>=interval)KeepAliveAction.SEND else KeepAliveAction.WAIT
    }
    fun sent(now:Long){check(action(now)==KeepAliveAction.SEND);pending=now}
    fun acknowledge(now:Long):Boolean {
        val at=pending ?: return false
        if(action(now)==KeepAliveAction.EXPIRED)return false
        pending=null;lastRequest=at;return true
    }
}
