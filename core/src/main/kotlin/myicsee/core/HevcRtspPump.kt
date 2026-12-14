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
    fun runTimed(maxFrames:Int,onAudio:((G711AudioFrame)->Unit)?,nowMs:(()->Long)?,onFrame:(HevcTimedFrame)->Unit):Int {
        require(maxFrames in 1..300)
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
                var frames=0;var packets=0
                while(frames<maxFrames || keepPending){
                    checkActive()
                    if(keep!=null && nowMs!=null){
                        val now=nowMs()
                        when(keep.action(now)){
                            KeepAliveAction.EXPIRED->fail()
                            KeepAliveAction.SEND->if(frames<maxFrames){keep.sent(now);send(session.keepAlive());keepPending=true}
                            KeepAliveAction.WAIT->Unit
                        }
                    }
                    if(++packets>65536)fail()
                    val incoming=reader.read() ?: fail()
                    checkActive()
                    if(keep!=null && nowMs!=null && keep.action(nowMs())==KeepAliveAction.EXPIRED)fail()
                    if(incoming is RtspWire.Response){
                        if(!keepPending || keep==null || nowMs==null || accept(incoming)!=RtspOutcome.OK || !keep.acknowledge(nowMs()))fail()
                        keepPending=false;continue
                    }
                    val packet=incoming as? RtspWire.Packet ?: fail()
                    if(frames>=maxFrames){
                        if(packet.channel>1 && audioDecoder==null)fail()
                        continue
                    }
                    if(packet.channel==1 || packet.channel==3 && audioDecoder!=null)continue // RTCP is not interpreted yet.
                    if(packet.channel==2 && audioDecoder!=null){
                        val frame=audioDecoder.accept(packet.bytes)
                        if(frame!=null && frames>0){checkActive();onAudio?.invoke(frame);checkActive()}
                        continue
                    }
                    if(packet.channel!=0 || packet.bytes.size<14)fail()
                    val observed=(8..11).fold(0L){n,i->(n shl 8) or (packet.bytes[i].toLong() and 255)}
                    val parsed=HevcRtpPacket.parse(packet.bytes,tracks.video.payload,ssrc ?: observed) ?: fail()
                    if(ssrc==null)ssrc=observed
                    val access=assembler.accept(parsed) ?: continue
                    val unit=recovery.accept(access) ?: continue
                    val pts=clock.ptsUs(unit.timestamp) ?: fail()
                    checkActive();onFrame(HevcTimedFrame(unit,pts));checkActive();frames++
                }
                send(session.teardown())
                // A few packets can be in flight while TEARDOWN is acknowledged.
                repeat(64){
                    checkActive()
                    when(val next=reader.read()){
                        is RtspWire.Response->{if(accept(next)!=RtspOutcome.OK)fail();return frames}
                        is RtspWire.Packet->if(next.channel>1 && audioDecoder==null)fail() else Unit
                        null->fail()
                    }
                }
                fail()
            }
        }finally{if(loginActive)gate.finish(result)}
    }
}
