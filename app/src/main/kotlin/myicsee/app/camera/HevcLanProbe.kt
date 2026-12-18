package myicsee.app.camera

import android.content.Context
import android.net.Network
import android.os.Handler
import android.os.SystemClock
import android.view.Surface
import myicsee.core.G711AudioFrame
import myicsee.core.HevcRtspPump
import myicsee.core.HevcTimedFrame
import myicsee.core.LiveDecoderPool
import myicsee.core.LoginGate
import myicsee.core.RtspLogin
import myicsee.core.RtspProbeLimits
import java.io.IOException
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val TIMEOUT_MS = 2500
private const val WATCHDOG_TICK_MS = 250

/** Explicit short diagnostic session; call on a dedicated worker, never on the UI thread.
 * Not used by the production player. The caller retains its lease until run returns.
 */
internal class HevcLanProbe(
    context: Context,
    private val network: Network,
    private val profile: CameraProfile,
    private val loginGate: LoginGate,
) : AutoCloseable {
    private val context = context.applicationContext

    @Volatile private var closed = false
    private var socket: Socket? = null
    private var used = false
    private val lock = Any()

    private fun current() = !closed && network == CameraReachability.network(context, profile)

    fun run(
        maxFrames: Int = 60,
        onFrame: (HevcTimedFrame) -> Unit,
    ): Int =
        runInternal(RtspProbeLimits.short(maxFrames), onFrame) {
        }

    private fun checkNetwork(active: Boolean) {
        if (!active) throw IOException("Camera network unavailable")
    }

    private fun runInternal(
        limits: RtspProbeLimits,
        onFrame: (HevcTimedFrame) -> Unit,
        onAudio: (
            (G711AudioFrame) -> Unit
        )? = null,
        onOffset: ((Long) -> Unit)? = null,
        onComplete: () -> Unit,
    ): Int {
        synchronized(lock) {
            check(!used && !closed)
            used = true
        }
        val deadline = SystemClock.elapsedRealtime() + limits.hardDeadlineMs

        fun active() = SystemClock.elapsedRealtime() < deadline && current()
        val watchdog = Executors.newSingleThreadScheduledExecutor()
        try {
            watchdog.scheduleWithFixedDelay({
                if (!runCatching { active() }.getOrDefault(false)) close()
            }, 0, WATCHDOG_TICK_MS.toLong(), TimeUnit.MILLISECONDS)
            checkNetwork(active())
            val connected = CameraSocketFactory(context, network, profile).createSocket(profile.host(), profile.port())
            connected.use { peer ->
                synchronized(lock) {
                    if (closed) throw IOException("Camera session closed")
                    socket = peer
                }
                peer.soTimeout = TIMEOUT_MS
                checkNetwork(active())
                val pump =
                    HevcRtspPump(
                        profile.endpoint,
                        RtspLogin(profile.user, profile.password, loginGate),
                        peer.getInputStream(),
                        peer.getOutputStream(),
                        ::active,
                    )
                val frames = pump.runLimited(limits, onAudio, SystemClock::elapsedRealtime, onOffset, onFrame)
                onComplete()
                return frames
            }
        } finally {
            close()
            watchdog.shutdownNow()
        }
    }

    class Output(
        val audioOutput: ArchiveAudioOutput? = null,
        val onOffset: ((Long) -> Unit)? = null,
        val onSize: ((Int, Int) -> Unit)? = null,
        val renderHandler: Handler? = null,
        val onRendered: (() -> Unit)? = null,
    )

    /** One experimental hardware decoder at a time; no claim about concurrent Media3 capacity. */
    fun runDecoded(
        surface: Surface,
        maxFrames: Int = 60,
        output: Output = Output(),
        extended: Boolean = false,
    ): Int {
        val audioOutput = output.audioOutput
        val limits = if (extended) RtspProbeLimits.extended() else RtspProbeLimits.short(maxFrames)
        val lease = decoderPool.acquire(this) ?: throw IOException("HEVC diagnostic decoder busy")
        try {
            val currentDecoder =
                HevcSurfaceDecoder(surface, ::current, output.onSize, output.renderHandler, output.onRendered)
            currentDecoder.use { decoder ->
                // The caller must explicitly enable audio/focus on main before transferring ownership.
                val audio =
                    audioOutput?.takeIf { it.isEnabled }?.let { out ->
                        { frame: G711AudioFrame -> out.writePcm(frame.samples) }
                    }
                runInternal(limits, decoder::accept, audio, output.onOffset, decoder::finish)
                return decoder.releasedForRender
            }
        } finally {
            try {
                audioOutput?.close()
            } finally {
                lease.close()
            }
        }
    }

    companion object {
        private val decoderPool = LiveDecoderPool(1)
    }

    override fun close() {
        val old =
            synchronized(lock) {
                closed = true
                socket.also { socket = null }
            }
        runCatching { old?.close() }
    }
}
