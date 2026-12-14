package myicsee.core

import java.io.IOException

/** Finite diagnostic presets. Deadline includes handshake, media and teardown. */
class RtspProbeLimits private constructor(
    val maxFrames:Int,val playDurationMs:Long?,val hardDeadlineMs:Long,
    internal val maxPackets:Int,internal val maxBytes:Long
) {
    companion object {
        fun short(maxFrames:Int=60):RtspProbeLimits {
            require(maxFrames in 1..300)
            return RtspProbeLimits(maxFrames,null,20_000L,65_536,256L*1024*1024)
        }
        fun extended()=RtspProbeLimits(14_400,120_000L,135_000L,262_144,512L*1024*1024)
    }
}

/** Single-worker counters for the media loop, starting at successful PLAY. */
class DiagnosticRunBudget(private val limits:RtspProbeLimits,private val startedMs:Long) {
    init { require(startedMs>=0) }
    var frames=0;private set
    private var packets=0
    private var bytes=0L
    fun reached(nowMs:Long):Boolean {
        require(nowMs>=startedMs)
        return frames>=limits.maxFrames || limits.playDurationMs?.let{nowMs-startedMs>=it}==true
    }
    fun frame(){check(frames<limits.maxFrames);frames++}
    fun read(size:Int){
        require(size in 0..65536)
        if(packets>=limits.maxPackets || size>limits.maxBytes-bytes)throw IOException("Diagnostic media budget exceeded")
        packets++;bytes+=size
    }
}
