package myicsee.app.camera

import android.content.Context
import android.net.Network
import android.os.PowerManager
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun streamHot(context: Context): Boolean =
    runCatching {
        val status = context.getSystemService(PowerManager::class.java)?.currentThermalStatus
        status != null && status >= PowerManager.THERMAL_STATUS_SEVERE
    }.getOrDefault(false)

/** No automatic changes to a saved camera profile. At most one cycle per visible connection. */
internal class AdaptivePolicy {
    private var lastPause: Long? = null
    private var down = false
    private var restored = false

    fun lower(now: Long, pause: Boolean, hot: Boolean): Boolean {
        if (down || restored) return false
        val last = lastPause
        if (pause) lastPause = now
        val repeated = pause && last != null && now - last in 1L..PAUSE_WINDOW
        if (!repeated && !hot) return false
        down = true
        return true
    }

    fun restore(steadyMs: Long, fresh: Boolean, cool: Boolean): Boolean {
        if (!down || restored || steadyMs < RESTORE_MS || !fresh || !cool) return false
        restored = true
        return true
    }

    companion object {
        const val RESTORE_MS = 60_000L
        private const val PAUSE_WINDOW = 30_000L
    }
}

/** One visible preview. No sampling loop or configuration writes. Only opted-in ONVIF cameras
 * can negotiate a smaller profile. The original keeps playing until a replacement is available.
 */
internal class StreamAdaptive(
    private val host: ComponentActivity,
    private val owner: CameraProfile,
    private val lens: Int,
    private val network: Network,
    private val change: (CameraProfile) -> Unit,
    private val denied: () -> Unit,
    private val hot: (Boolean) -> Unit,
    private val fresh: (Long) -> Boolean,
) : AutoCloseable {
    private val policy = AdaptivePolicy()
    private val power = host.getSystemService(PowerManager::class.java)
    private var status = runCatching { power?.currentThermalStatus }.getOrNull() ?: PowerManager.THERMAL_STATUS_NONE
    private var closed = false
    private var playing = false
    private var reduced = false
    private var lastReady = 0L
    private var task: Job? = null
    private var query: TileProfileRequest? = null
    private var recovery: Job? = null
    private val severe get() = status >= PowerManager.THERMAL_STATUS_SEVERE
    private val cool get() = status <= PowerManager.THERMAL_STATUS_LIGHT
    private val listener = PowerManager.OnThermalStatusChangedListener { level ->
        if (!closed) {
            status = level
            hot(severe)
            if (playing && severe) consider(false)
            if (!cool) {
                recovery?.cancel()
                recovery = null
            } else if (playing && reduced) {
                scheduleRestore()
            }
        }
    }

    fun start() {
        hot(severe)
        runCatching { power?.addThermalStatusListener(host.mainExecutor, listener) }
    }

    fun ready() {
        if (closed || playing) return
        playing = true
        lastReady = SystemClock.elapsedRealtime()
        if (reduced) scheduleRestore() else consider(false)
    }

    fun buffering() {
        if (closed || !playing) return
        playing = false
        recovery?.cancel()
        recovery = null
        if (!reduced) consider(true)
    }

    private fun allowed() = !closed && adaptiveTiles(host, owner.id) && automaticPlayback(host, owner.id) &&
        network == CameraReachability.network(host, owner)

    private fun consider(pause: Boolean) {
        if (closed || !policy.lower(SystemClock.elapsedRealtime(), pause, severe) || !allowed()) return
        val request = TileProfileRequest()
        query = request
        task = host.lifecycleScope.launch {
            val alternative = try {
                request.find(host, owner, lens, network)
            } catch (_: CameraAccessDenied) {
                if (!closed) denied()
                return@launch
            } catch (_: SecurityException) {
                return@launch
            } finally {
                request.close()
                query = null
            }
            if (alternative != null && allowed()) {
                reduced = true
                playing = false
                change(alternative)
            }
        }
    }

    private fun scheduleRestore() {
        if (!cool || recovery != null || !reduced) return
        recovery = host.lifecycleScope.launch {
            delay(AdaptivePolicy.RESTORE_MS)
            recovery = null
            val now = SystemClock.elapsedRealtime()
            if (playing && allowed() && policy.restore(now - lastReady, fresh(now), cool)) {
                reduced = false
                playing = false
                change(if (lens == 0) owner else owner.secondLens() ?: return@launch)
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        task?.cancel()
        query?.close()
        recovery?.cancel()
        runCatching { power?.removeThermalStatusListener(listener) }
    }
}
