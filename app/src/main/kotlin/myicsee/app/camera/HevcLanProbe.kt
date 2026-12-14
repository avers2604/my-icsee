package myicsee.app.camera

import android.content.Context
import android.net.Network
import android.os.SystemClock
import android.os.Handler
import android.view.Surface
import java.io.IOException
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import myicsee.core.G711AudioFrame
import myicsee.core.HevcRtspPump
import myicsee.core.HevcTimedFrame
import myicsee.core.LoginGate
import myicsee.core.LiveDecoderPool
import myicsee.core.RtspProbeLimits

/** Explicit short diagnostic session; call on a dedicated worker, never on the UI thread.
 * Not used by the production player. The caller retains its lease until run returns.
 */
internal class HevcLanProbe(context:Context, private val network:Network,
    private val profile:CameraProfile, private val loginGate:LoginGate):AutoCloseable {
    private val context=context.applicationContext
    @Volatile private var closed=false
    private var socket:Socket?=null
    private var used=false
    private val lock=Any()
    private fun current() = !closed && network==CameraReachability.network(context,profile)
    fun run(maxFrames:Int=60,onFrame:(HevcTimedFrame)->Unit):Int = runInternal(RtspProbeLimits.short(maxFrames),onFrame){}
    private fun runInternal(limits:RtspProbeLimits,onFrame:(HevcTimedFrame)->Unit,onAudio:((G711AudioFrame)->Unit)?=null,onOffset:((Long)->Unit)?=null,onComplete:()->Unit):Int {
        synchronized(lock){check(!used && !closed);used=true}
        val deadline=SystemClock.elapsedRealtime()+limits.hardDeadlineMs
        fun active()=SystemClock.elapsedRealtime()<deadline && current()
        val watchdog=Executors.newSingleThreadScheduledExecutor()
        try {
            watchdog.scheduleAtFixedRate({
                if(!runCatching{active()}.getOrDefault(false))close()
            },0,250,TimeUnit.MILLISECONDS)
            if(!active())throw IOException("Camera network unavailable")
            val connected=CameraSocketFactory(context,network,profile).createSocket(profile.host(),profile.port())
            connected.use { peer ->
                synchronized(lock){
                    if(closed)throw IOException("Camera session closed")
                    socket=peer
                }
                peer.soTimeout=2500
                if(!active())throw IOException("Camera network unavailable")
                val pump=HevcRtspPump(profile.endpoint,profile.user,profile.password,loginGate,
                    peer.getInputStream(),peer.getOutputStream(),::active)
                val frames=pump.runLimited(limits,onAudio,SystemClock::elapsedRealtime,onOffset,onFrame)
                onComplete()
                return frames
            }
        } finally {
            close()
            watchdog.shutdownNow()
        }
    }
    /** One experimental hardware decoder at a time; no claim about concurrent Media3 capacity. */
    fun runDecoded(
        surface:Surface,maxFrames:Int=60,audioOutput:ArchiveAudioOutput?=null,onOffset:((Long)->Unit)?=null,
        onSize:((Int,Int)->Unit)?=null,renderHandler:Handler?=null,onRendered:(()->Unit)?=null,
        extended:Boolean=false
    ):Int {
        val limits=if(extended)RtspProbeLimits.extended() else RtspProbeLimits.short(maxFrames)
        val lease=decoderPool.acquire(this) ?: throw IOException("HEVC diagnostic decoder busy")
        try{
            HevcSurfaceDecoder(surface,::current,onSize,renderHandler,onRendered).use { decoder ->
                // The caller must explicitly enable audio/focus on main before transferring ownership.
                val audio=audioOutput?.takeIf{it.isEnabled}?.let{out->{frame:G711AudioFrame->out.writePcm(frame.samples)}}
                runInternal(limits,decoder::accept,audio,onOffset,decoder::finish)
                return decoder.releasedForRender
            }
        }finally{try{audioOutput?.close()}finally{lease.close()}}
    }
    companion object {private val decoderPool=LiveDecoderPool(1)}
    override fun close(){
        val old=synchronized(lock){closed=true;socket.also{socket=null}}
        runCatching{old?.close()}
    }
}
