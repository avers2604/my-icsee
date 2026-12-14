package myicsee.core

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class HevcTimedFrame(val unit:HevcDecodeUnit,val ptsUs:Long)

/** Single-owner, video and opt-in audio experimental pump. No sockets created here.
 * Caller must provide one approved connection, read/write deadlines, cancellation and a shared per-device login gate.
 */
class HevcRtspPump(
    private val origin:String, private val user:String, private val password:String,
    private val gate:LoginGate, input:InputStream, private val output:OutputStream,
    private val active:()->Boolean
) {
    private val reader=RtspWireReader(input,setOf(0,1,2,3))
    private var used=false
    private fun fail():Nothing=throw IOException("HEVC RTSP session failed")
    private fun checkActive(){if(!active())fail()}
    private fun send(request:RtspRequest){checkActive();output.write(request.bytes());output.flush();checkActive()}
    private fun response():RtspWire.Response {
        checkActive()
        val r=reader.read() as? RtspWire.Response ?: fail()
        checkActive()
        return r
    }
    fun run(maxFrames:Int,onFrame:(HevcTimedFrame)->Unit):Int = run(maxFrames,null,onFrame)
    fun run(maxFrames:Int,onAudio:((G711AudioFrame)->Unit)?,onFrame:(HevcTimedFrame)->Unit):Int = runTimed(maxFrames,onAudio,null,onFrame)
    fun runTimed(maxFrames:Int,onAudio:((G711AudioFrame)->Unit)?,nowMs:(()->Long)?,onFrame:(HevcTimedFrame)->Unit):Int = runObserved(maxFrames,onAudio,nowMs,null,onFrame)
    /** Offset callback is diagnostic capture-time difference, not a playout correction. */
    fun runObserved(maxFrames:Int,onAudio:((G711AudioFrame)->Unit)?,nowMs:(()->Long)?,onOffset:((Long)->Unit)?,onFrame:(HevcTimedFrame)->Unit):Int =
        runLimited(RtspProbeLimits.short(maxFrames),onAudio,nowMs,onOffset,onFrame)

    /** Finite media loop; external owner must enforce the preset's hard deadline. */
    fun runLimited(limits:RtspProbeLimits,onAudio:((G711AudioFrame)->Unit)?,nowMs:(()->Long)?,onOffset:((Long)->Unit)?,onFrame:(HevcTimedFrame)->Unit):Int {
        require(limits.playDurationMs==null || nowMs!=null)
        check(!used);used=true
        checkActive()
        if(!gate.begin())fail()
        var loginActive=true
        var result=LoginResult.NETWORK_ERROR
        try {
            RtspSession(origin,user,password).use { session ->
                fun accept(r:RtspWire.Response):RtspOutcome {
                    val outcome=session.accept(r.status,r.cseq,r.headers)
                    if(outcome==RtspOutcome.FAILED && r.status in setOf(401,403))result=LoginResult.REJECTED
                    return outcome
                }
                send(session.describe());var description=response()
                var outcome=accept(description)
                if(outcome==RtspOutcome.RETRY){send(session.describe());description=response();outcome=accept(description)}
                if(outcome!=RtspOutcome.OK)fail()
                val tracks=HevcSdp.parse(origin,description.headers["content-base"],description.body) ?: fail()
                send(session.setup(tracks.video.control))
                val setup=response();if(accept(setup)!=RtspOutcome.OK)fail()
                var ssrc=setup.headers["transport"]?.let{
                    Regex("(?:^|;)ssrc=([0-9a-f]{8})(?:;|$)",RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)?.toLongOrNull(16)
                }
                val audio=if(onAudio!=null)tracks.audio else null
                val audioDecoder=if(audio!=null){
                    send(session.setupAudio(audio.control))
                    val audioSetup=response();if(accept(audioSetup)!=RtspOutcome.OK)fail()
                    val audioSsrc=audioSetup.headers["transport"]?.let{
                        Regex("(?:^|;)ssrc=([0-9a-f]{8})(?:;|$)",RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)?.toLongOrNull(16)
                    }
                    G711RtpDecoder(audio.payload,audio.codec,audioSsrc)
                }else null
                val playStarted=nowMs?.invoke()
                send(session.play());if(accept(response())!=RtspOutcome.OK)fail()
                val keep=playStarted?.let{RtspKeepAlive(session.sessionTimeoutSeconds,it)}
                var keepPending=false
                gate.finish(LoginResult.SUCCESS);loginActive=false
                val assembler=HevcRtpAssembler();val recovery=HevcRecoveryGate();val clock=Rtp90kClock()
                if(tracks.parameterSets.isNotEmpty())recovery.accept(HevcAccessUnit(0L,tracks.parameterSets,false))
                val timing=if(onOffset!=null && nowMs!=null && audioDecoder!=null)RtcpAvObserver() else null
                val budget=DiagnosticRunBudget(limits,nowMs?.invoke() ?: 0L)
                fun reached()=budget.reached(nowMs?.invoke() ?: 0L)
                while(!reached() || keepPending){
                    checkActive()
                    if(keep!=null && nowMs!=null){
                        val now=nowMs()
                        when(keep.action(now)){
                            KeepAliveAction.EXPIRED->fail()
                            KeepAliveAction.SEND->if(!reached()){keep.sent(now);send(session.keepAlive());keepPending=true}
                            KeepAliveAction.WAIT->Unit
                        }
                    }
                    val incoming=reader.read() ?: fail()
                    checkActive()
                    budget.read(when(incoming){is RtspWire.Response->incoming.body.size;is RtspWire.Packet->incoming.bytes.size})
                    if(keep!=null && nowMs!=null && keep.action(nowMs())==KeepAliveAction.EXPIRED)fail()
                    if(incoming is RtspWire.Response){
                        if(!keepPending || keep==null || nowMs==null || accept(incoming)!=RtspOutcome.OK || !keep.acknowledge(nowMs()))fail()
                        keepPending=false;continue
                    }
                    val packet=incoming as? RtspWire.Packet ?: fail()
                    if(reached()){
                        if(packet.channel>1 && audioDecoder==null)fail()
                        continue
                    }
                    if(packet.channel==1 || packet.channel==3 && audioDecoder!=null){
                        if(timing!=null && nowMs!=null){
                            val now=nowMs()
                            if(timing.report(packet.channel,packet.bytes,now))timing.offsetUs(now)?.let{onOffset?.invoke(it)}
                        }
                        continue
                    }
                    if(packet.channel==2 && audioDecoder!=null){
                        val frame=audioDecoder.accept(packet.bytes)
                        if(frame!=null && budget.frames>0){
                            if(timing!=null && nowMs!=null){
                                val source=audioDecoder.sourceSsrc
                                val timestamp=audioDecoder.lastRtpTimestamp
                                val now=nowMs()
                                if(source!=null && timestamp!=null && timing.sample(2,source,timestamp,now))
                                    timing.offsetUs(now)?.let{onOffset?.invoke(it)}
                            }
                            checkActive();onAudio?.invoke(frame);checkActive()
                        }
                        continue
                    }
                    if(packet.channel!=0 || packet.bytes.size<14)fail()
                    val observed=(8..11).fold(0L){n,i->(n shl 8) or (packet.bytes[i].toLong() and 255)}
                    val parsed=HevcRtpPacket.parse(packet.bytes,tracks.video.payload,ssrc ?: observed) ?: fail()
                    if(ssrc==null)ssrc=observed
                    val access=assembler.accept(parsed) ?: continue
                    if(access.discontinuity)timing?.reset()
                    val unit=recovery.accept(access) ?: continue
                    val pts=clock.ptsUs(unit.timestamp) ?: fail()
                    if(timing!=null && nowMs!=null)timing.sample(0,observed,unit.timestamp,nowMs())
                    checkActive();onFrame(HevcTimedFrame(unit,pts));checkActive();budget.frame()
                }
                if(budget.frames==0)fail()
                send(session.teardown())
                // A few packets can be in flight while TEARDOWN is acknowledged.
                repeat(64){
                    checkActive()
                    when(val next=reader.read()){
                        is RtspWire.Response->{if(accept(next)!=RtspOutcome.OK)fail();return budget.frames}
                        is RtspWire.Packet->if(next.channel>1 && audioDecoder==null)fail() else Unit
                        null->fail()
                    }
                }
                fail()
            }
        }finally{if(loginActive)gate.finish(result)}
    }
}
