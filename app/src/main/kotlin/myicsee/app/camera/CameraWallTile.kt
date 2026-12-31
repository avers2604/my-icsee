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
    private var routeLoss: (() -> Unit)? = null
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
    private val handoff = TileHandoff()
    private var link: StreamLink? = null
    private var observer: StreamReturn? = null
    private var adaptation: StreamAdaptive? = null
    private var lateAttempt = false
    var watching by mutableStateOf(false)
        private set
    var hot by mutableStateOf(false)
        private set
    var adapted by mutableStateOf(false)
        private set
    var connection by mutableStateOf<TileNetwork?>(null)
        private set
    var switching by mutableStateOf(false)
        private set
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

    fun canTransfer() = home != null && home.reason(source) == null && !lightweight && !switching &&
        !buffering && !recovering && seen && stream?.canDetach() == true

    fun detach(): PendingVideo? {
        val camera = original ?: return null
        val owner = ticket ?: return null
        val path = link ?: return null
        if (!canTransfer() || path != StreamLink.current(host, camera.id, camera.host())) return null
        val video = stream?.detach() ?: return null
        ticket = null
        stop()
        return PendingVideo(video, owner, camera, path)
    }

    private fun stopWatching() {
        observer?.close()
        observer = null
        watching = false
    }

    fun start() {
        stopWatching()
        begin(0)
    }

    private fun begin(attempt: Int, expected: StreamLink? = null) {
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
                    begin(attempt + 1, expected)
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
                    if (expected != null && (!automaticPlayback(host, saved.id) ||
                            expected != StreamLink.current(host, saved.id, profile.host()) ||
                            !host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
                    ) {
                        fail(R.string.camera_preview_network)
                        return@launch
                    }
                    connect(saved, profile, request, expected?.network)
                }
            }
    }

    private suspend fun connect(
        owner: CameraProfile,
        profile: CameraProfile,
        request: WallAdmission.Ticket,
        expected: Network? = null,
    ) {
        val lost =
            if (HomeVpn.selected(host, profile.id)) R.string.home_vpn_lost else R.string.camera_preview_network
        val lostCallback: () -> Unit = {
            if (ticket === request) changeRoute(owner, profile, request, lost)
        }
        routeLoss = lostCallback
        val route = PreviewRoute(host, lostCallback)
        watch = route
        val network =
            try {
                route.watch(profile, expected)
            } catch (_: RuntimeException) {
                null
            }
        if (network == null) {
            fail(lost)
            return
        }
        original = profile
        val endpoint = runCatching {
            CameraLan.endpoint(host, checkNotNull(ConnectLan.parsePrivateV4(profile.host())), owner.id)
        }.getOrNull()
        if (endpoint == null || endpoint.network != network) {
            fail(lost)
            return
        }
        connection = endpoint.connectionLabel(host)
        link = StreamLink.from(endpoint)
        val lighter = if (endpoint.remote) vpnLightTiles(host, owner.id) else lightTiles(host, owner.id)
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
        if (ticket !== request) return
        if (!lighter && profile.hasOnvif() && adaptiveTiles(host, owner.id) && automaticPlayback(host, owner.id)) {
            adaptation = StreamAdaptive(
                host, owner, source.lens, network,
                change = { replacement ->
                    if (ticket === request && link == StreamLink.current(host, profile.id, profile.host())) {
                        val previous = stream
                        stream = null
                        previous?.close()
                        stableJob?.cancel()
                        adapted = replacement.endpoint != profile.endpoint
                        play(if (adapted) replacement else profile, network, compatible = false)
                    }
                },
                denied = { if (ticket === request) refuseLight() },
                hot = { if (ticket === request) hot = it },
                fresh = { now -> stream?.let { it.ready && now - it.videoClock.get() in 0L..(STABLE_MS / 2) } == true },
            ).also { it.start() }
        }
        play(trial ?: profile, network, compatible = false)
    }

    private fun stopAdaptation() {
        adaptation?.close()
        adaptation = null
        hot = false
        adapted = false
    }

    private fun changeRoute(
        owner: CameraProfile,
        profile: CameraProfile,
        request: WallAdmission.Ticket,
        @StringRes lost: Int,
    ) {
        // Only the already approved partner can receive this profile. A new LAN with the same
        // subnet does not qualify. Other tiles keep their decoder and route throughout.
        val next = approvedAlternative(host, profile, watch?.network)
        val foreground = !host.isFinishing && host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        if (next == null || !handoff.take(
                rendered = seen,
                automatic = automaticPlayback(host, owner.id),
                resumed = foreground,
                approved = home?.reason(source) == null && !switching,
            )
        ) {
            fail(lost)
            return
        }
        stopAdaptation()
        switching = true
        buffering = true
        connection = null
        stableJob?.cancel()
        recoveryJob?.cancel()
        job?.cancel()
        watch?.close()
        watch = null
        val previous = stream
        stream = null
        previous?.close()
        job = host.lifecycleScope.launch {
            if (ticket !== request) return@launch
            if (!automaticPlayback(host, owner.id) || !PairedRoutes.enabled(host, owner.id)) {
                fail(lost)
                return@launch
            }
            connect(owner, profile, request, next)
        }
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
            routeLoss?.invoke() ?: fail(R.string.camera_preview_network)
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
        stopAdaptation()
        stopWatching()
        link = null
        lateAttempt = false
        recoveryJob?.cancel()
        recoveryJob = null
        stableJob?.cancel()
        stableJob = null
        recovery.reset()
        handoff.reset()
        connection = null
        switching = false
        recovering = false
        lightweight = false
        seen = false
        current = null
        original = null
        routeLoss = null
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
        val before = link
        val wait = home != null && before != null && !lateAttempt &&
            waitForLiveReturn(message, seen, automaticPlayback(host, source.camera.id))
        stop()
        (home ?: HomeRefusals.session).note(source, message)
        error = message
        if (announce) StreamAlerts.lost(host, source.camera.id, source.lens, source.camera.dualLens)
        if (wait && before != null && !host.isFinishing && host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            val monitor = StreamReturn(host, source, before) { approved ->
                stopWatching()
                if (approved != null && home?.reason(source) == null &&
                    !host.isFinishing && automaticPlayback(host, source.camera.id)
                ) {
                    lateAttempt = true
                    begin(0, approved)
                }
            }
            if (monitor.start()) {
                observer = monitor
                watching = true
            }
        }
    }

    override fun failed(
        stream: LiveCameraStream,
        message: Int,
    ) {
        if (this.stream !== stream) return
        stopAdaptation()
        if (lightweight && LiveFailure.accessIssue(message)) {
            refuseLight()
            return
        }
        // The player can observe a lost network before Android dispatches onLost.
        // The same gate rechecks the approved destination and limits both paths together.
        if (handoff.routeError(message)) {
            routeLoss?.invoke() ?: fail(message)
            return
        }
        val request = ticket
        val network = watch?.network
        val plan = recovery.next(message, !lateAttempt && automaticPlayback(host, source.camera.id), lightweight)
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
            switching = false
            if (home == null && !seen) {
                // Wall playback always starts with a user action. Wait for a rendered frame
                // before changing the next Home selection or clearing an earlier refusal.
                HomeRefusals.session.retry(source)
                HomeLenses(host).remember(source.camera, source.lens)
            }
            seen = true
            adaptation?.ready()
            StreamAlerts.restored(host, source.camera.id, source.lens)
            stableJob?.cancel()
            val started = SystemClock.elapsedRealtime()
            stableJob = host.lifecycleScope.launch {
                delay(STABLE_MS)
                if (this@CameraWallTile.stream !== stream || !stream.ready) return@launch
                if (steadyVideo(started, stream.videoClock.get(), SystemClock.elapsedRealtime())) {
                    lateAttempt = false
                    recovery.reset()
                    handoff.reset()
                }
            }
        }
    }

    override fun buffering(stream: LiveCameraStream) {
        if (this.stream === stream) {
            stableJob?.cancel()
            stableJob = null
            adaptation?.buffering()
            buffering = true
        }
    }

    override fun audioUnavailable(stream: LiveCameraStream) = Unit
}
