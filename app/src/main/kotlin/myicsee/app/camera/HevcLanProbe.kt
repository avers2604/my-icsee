package myicsee.app.camera

import android.content.Context
import android.net.Network
import android.os.SystemClock
import java.io.IOException
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import myicsee.core.HevcRtspPump
import myicsee.core.HevcTimedFrame
import myicsee.core.LoginGate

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
    fun run(maxFrames:Int=60,onFrame:(HevcTimedFrame)->Unit):Int {
        synchronized(lock){check(!used && !closed);used=true}
        require(maxFrames in 1..300)
        val deadline=SystemClock.elapsedRealtime()+20_000L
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
                return pump.run(maxFrames,onFrame)
            }
        } finally {
            close()
            watchdog.shutdownNow()
        }
    }
    override fun close(){
        val old=synchronized(lock){closed=true;socket.also{socket=null}}
        runCatching{old?.close()}
    }
}
