package myicsee.app.camera

import android.net.Network
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myicsee.app.R

private const val LEASE_POLL_MS = 100L
private const val LEASE_POLLS = 25

/** One user-selected camera with its own route, first-frame timeout and retry button. */
internal class CameraWallTile(
    private val host: ComponentActivity,
    val index: Int,
    initial: WallSource,
    private val admission: WallAdmission,
    private val home: HomeRefusals? = null,
    private val read: suspend (String) -> CameraProfile? = { id ->
        withContext(Dispatchers.IO) { CameraVault(host).read(id) }
    },
) : LiveCameraStream.Callbacks {
    var source by mutableStateOf(initial)
        private set
    var error by mutableIntStateOf(0)
        private set
    var buffering by mutableStateOf(false)
        private set
    var frame by mutableStateOf<CameraVideoFrame?>(null)
        private set
    val active get() = frame != null
    private var stream: LiveCameraStream? = null
    private var watch: PreviewRoute? = null
    private var job: Job? = null
    private var waiting: Job? = null
    var aspect by mutableStateOf<Double?>(null)
        private set
    private var ticket: WallAdmission.Ticket? = null
    private var lookup: TileProfileRequest? = null
    private var original: CameraProfile? = null
    private var current: CameraProfile? = null
    private var recoveryJob: Job? = null
    private var stableJob: Job? = null
    private val recovery = TileRecovery()
    private var seen = false
    var recovering by mutableStateOf(false)
        private set
    var lightweight by mutableStateOf(false)
        private set

    fun select(next: WallSource) {
        if (next == source) return
        stop()
        source = next
    }

    fun start() = begin(0)

    private fun begin(attempt: Int) {
        if (waiting != null || active || !host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val choice = source
        home?.reason(choice)?.let {
            error = it
            return
        }
        val request = admission.enter(choice)
        if (request == null) {
            // The previous viewer may release in onStop after the home Activity resumes.
            // Only wait on the local decoder gate, never retry a connection or authentication.
            if (home != null && attempt < LEASE_POLLS) {
                error = 0
                buffering = true
                waiting = host.lifecycleScope.launch {
                    delay(LEASE_POLL_MS)
                    waiting = null
                    begin(attempt + 1)
                }
                return
            }
            buffering = false
            error = R.string.playback_resources_busy
            return
        }
        ticket = request
        frame =
            CameraVideoFrame(host).apply {
                if (home != null) {
                    // Show the entire combined frame on Home, without replacing the viewer's saved crop.
                    onAspectChanged = { value -> if (ticket === request) aspect = value }
                } else if (!choice.camera.dualLens) {
                    selectRegion(FrameRegionPicker.load(host, choice.camera.id))
                }
            }
        buffering = true
        error = 0
        job =
            host.lifecycleScope.launch {
                val saved = read(choice.camera.id)
                if (ticket !== request) return@launch
                val profile = if (choice.lens == 0) saved else saved?.secondLens()
                if (saved == null || profile == null || profile.host() != choice.camera.host) {
                    fail(R.string.unreadable)
                } else {
                    connect(saved, profile, request)
                }
            }
    }

    private suspend fun connect(
        owner: CameraProfile,
        profile: CameraProfile,
        request: WallAdmission.Ticket,
    ) {
        val lost =
            if (HomeVpn.selected(host, profile.id)) R.string.home_vpn_lost else R.string.camera_preview_network
        val route = PreviewRoute(host) { if (ticket === request) fail(lost) }
        watch = route
        val network =
            try {
                route.watch(profile, null)
            } catch (_: RuntimeException) {
                null
            }
        if (network == null) {
            fail(lost)
            return
        }
        original = profile
        val remote = runCatching {
            CameraLan.endpoint(host, checkNotNull(ConnectLan.parsePrivateV4(profile.host())), owner.id)
        }.getOrNull()?.let { it.network == network && it.remote } == true
        val lighter = if (remote) vpnLightTiles(host, owner.id) else lightTiles(host, owner.id)
        val trial = if (profile.hasOnvif() && lighter) {
            val query = TileProfileRequest()
            lookup = query
            try {
                query.find(host, owner, source.lens, network)
            } catch (_: CameraAccessDenied) {
                if (ticket === request) refuseLight()
                return
            } catch (_: SecurityException) {
                if (ticket === request) fail(lost)
                return
            } finally {
                query.close()
                if (lookup === query) lookup = null
            }
        } else {
            null
        }
        if (ticket === request) play(trial ?: profile, network, compatible = false)
    }

    private fun refuseLight() {
        // Do not probe a denied endpoint again on scroll or after a restart.
        disableLightTiles(host, source.camera.id)
        fail(R.string.stream_light_denied)
    }

    private fun play(
        profile: CameraProfile,
        network: Network,
        compatible: Boolean,
    ) {
        if (host.isFinishing || !host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            stop()
            return
        }
        home?.reason(source)?.let {
            fail(it)
            return
        }
        if (network != watch?.network || network != CameraReachability.network(host, profile)) {
            fail(if (HomeVpn.selected(host, profile.id)) R.string.home_vpn_lost else R.string.camera_preview_network)
            return
        }
        val player = LiveCameraStream(index, this)
        player.compatible = compatible
        current = profile
        lightweight = profile !== original
        stream = player
        player.open(checkNotNull(frame), profile, network, dual = true)
    }

    fun stop() {
        recoveryJob?.cancel()
        recoveryJob = null
        stableJob?.cancel()
        stableJob = null
        recovery.reset()
        recovering = false
        lightweight = false
        seen = false
        current = null
        original = null
        waiting?.cancel()
        waiting = null
        job?.cancel()
        job = null
        lookup?.close()
        lookup = null
        watch?.close()
        watch = null
        val previous = stream
        stream = null
        previous?.close()
        frame?.onAspectChanged = null
        frame?.keepScreenOn = false
        ticket?.close()
        ticket = null
        frame = null
        buffering = false
        error = 0
    }

    private fun fail(
        @StringRes message: Int,
    ) {
        val announce = seen && !LiveFailure.accessIssue(message) && message != R.string.stream_light_denied
        stop()
        home?.note(source, message)
        error = message
        if (announce) StreamAlerts.lost(host, source.camera.id, source.lens, source.camera.dualLens)
    }

    override fun failed(
        stream: LiveCameraStream,
        message: Int,
    ) {
        if (this.stream !== stream) return
        if (lightweight && LiveFailure.accessIssue(message)) {
            refuseLight()
            return
        }
        val request = ticket
        val network = watch?.network
        val plan = recovery.next(message, automaticPlayback(host, source.camera.id), lightweight)
        val profile = if (plan?.useOriginal == true) original else current
        if (plan == null || request == null || network == null || profile == null) {
            fail(message)
            return
        }
        // Keep this lane, its surface and its exact route, but retire the failed decoder.
        stableJob?.cancel()
        stableJob = null
        this.stream = null
        stream.close()
        recovering = true
        buffering = true
        recoveryJob = host.lifecycleScope.launch {
            delay(plan.delayMs)
            recoveryJob = null
            if (ticket !== request) return@launch
            if (!automaticPlayback(host, source.camera.id)) {
                fail(message)
                return@launch
            }
            play(profile, network, plan.compatible)
        }
    }

    override fun streaming(stream: LiveCameraStream) {
        if (this.stream === stream) {
            frame?.keepScreenOn = home == null
            buffering = false
            recovering = false
            seen = true
            StreamAlerts.restored(host, source.camera.id, source.lens)
            stableJob?.cancel()
            val started = SystemClock.elapsedRealtime()
            stableJob = host.lifecycleScope.launch {
                delay(STABLE_MS)
                if (this@CameraWallTile.stream !== stream || !stream.ready) return@launch
                if (steadyVideo(started, stream.videoClock.get(), SystemClock.elapsedRealtime())) recovery.reset()
            }
        }
    }

    override fun buffering(stream: LiveCameraStream) {
        if (this.stream === stream) {
            stableJob?.cancel()
            stableJob = null
            buffering = true
        }
    }

    override fun audioUnavailable(stream: LiveCameraStream) = Unit
}
