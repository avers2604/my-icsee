package myicsee.app.camera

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
                if (profile == null || profile.host() != choice.camera.host) {
                    fail(R.string.unreadable)
                } else {
                    connect(profile, request)
                }
            }
    }

    private fun connect(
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
        val player = LiveCameraStream(index, this)
        stream = player
        player.open(checkNotNull(frame), profile, network, dual = true)
    }

    fun stop() {
        waiting?.cancel()
        waiting = null
        job?.cancel()
        job = null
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
        stop()
        home?.note(source, message)
        error = message
    }

    override fun failed(
        stream: LiveCameraStream,
        message: Int,
    ) {
        if (this.stream === stream) fail(message)
    }

    override fun streaming(stream: LiveCameraStream) {
        if (this.stream === stream) {
            frame?.keepScreenOn = home == null
            buffering = false
        }
    }

    override fun buffering(stream: LiveCameraStream) {
        if (this.stream === stream) buffering = true
    }

    override fun audioUnavailable(stream: LiveCameraStream) = Unit
}
