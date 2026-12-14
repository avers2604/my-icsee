package myicsee.core

/** Per-session capture-time diagnostic. Never changes the playout clock. */
class RtcpAvObserver {
    private class Track {
        var source:Long?=null
        var rtp=0L
        var sampledAt=-1L
        var sr:RtcpSenderReport?=null
        var reportedAt=-1L
    }
    private var video=Track();private var audio=Track()
    fun reset(){video=Track();audio=Track()}
    private fun track(channel:Int)=when(channel){0,1->video;2,3->audio;else->null}
    fun sample(channel:Int,ssrc:Long,rtp:Long,nowMs:Long):Boolean {
        if(channel!=0 && channel!=2 || ssrc !in 0..0xffffffffL || rtp !in 0..0xffffffffL || nowMs<0)return false
        val t=track(channel) ?: return false
        if(t.source?.let{it!=ssrc}==true || nowMs<t.sampledAt || nowMs<t.reportedAt)return false
        t.source=ssrc;t.rtp=rtp;t.sampledAt=nowMs
        return true
    }
    fun report(channel:Int,bytes:ByteArray,nowMs:Long):Boolean {
        if(channel!=1 && channel!=3 || nowMs<0)return false
        val t=track(channel) ?: return false
        if(nowMs<t.reportedAt || nowMs<t.sampledAt)return false
        val sr=RtcpSenderReport.parse(bytes,t.source ?: return false) ?: return false
        t.sr=sr;t.reportedAt=nowMs
        return true
    }
    fun offsetUs(nowMs:Long):Long? {
        if(nowMs<0)return null
        if(listOf(video.sampledAt,audio.sampledAt,video.reportedAt,audio.reportedAt).any{it<0 || nowMs<it || nowMs-it>5000L})return null
        return RtcpAvClock.audioMinusVideoUs(video.sr ?: return null,audio.sr ?: return null,video.rtp,audio.rtp)
    }
}
