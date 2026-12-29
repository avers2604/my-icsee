package myicsee.app.camera

import android.content.res.Configuration
import android.net.Network
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.annotation.StringRes
import androidx.core.view.WindowCompat
import myicsee.app.R
import myicsee.core.ActiveLens
import myicsee.core.PlaybackAdmission
import myicsee.core.PlaybackKind
import myicsee.core.PreviewLayoutPolicy
import java.time.LocalDate

/** Android lifecycle owner. Playback, control dialogs and microphone have distinct lifetimes. */
@Suppress("TooManyFunctions")
internal class CameraPreviewActivity :
    ComponentActivity(),
    LiveCameraStream.Callbacks {
    companion object {
        const val EXTRA_ID = "camera_id"
        const val EXTRA_LENS = "camera_lens"
        private const val GRID_MODE = "camera_grid_mode"
        private const val SHOW_BOTH = "show_both"
        const val EXTRA_ARCHIVE_DAY = "archive_day"
        const val EXTRA_ARCHIVE_CHANNEL = "archive_channel"
        private const val LAST_CHANNEL = 63
    }

    private val cameras = mutableListOf<CameraProfile>()
    lateinit var camera: CameraProfile
        private set
    private lateinit var ui: LivePreviewUi
    private lateinit var talk: PreviewTalk
    private val prefs = ViewerPrefs(this)
    private val route = PreviewRoute(this) { routeLost() }
    private val primary = LiveCameraStream(0, this)
    private val secondary = LiveCameraStream(1, this)
    private val lens = ActiveLens()
    private val active get() = if (lens.index == 1) secondary else primary
    private val device get() = lens.allowsDeviceCommands(camera.hasSecondLens())
    private val lensSelection = mutableMapOf<String, Int>()
    private val selectedFrame get() = if (dual && lens.index == 1) checkNotNull(ui.second) else ui.first
    val interactive get() = started && resumed && !isFinishing && !pipRequested && !isInPictureInPictureMode
    private var lease: PlaybackAdmission.Lease? = null
    private var dialog: AutoCloseable? = null
    private var initialArchive: LocalDate? = null
    private var initialChannel: Int? = null
    private var selected = -1
    private var mode = 1
    private var dual = false
    private var audioOn = false
    private val recovery = PreviewRecovery(this, route)
    private val automatic = AutoPlayback(this, prefs, recovery::rememberStream)
    private lateinit var tools: ViewerTools
    private var focusMode = false
    private var pipRequested = false
    private var returning = false
    private var resumeNetwork: Network? = null
    private var resumeStreams: Set<Int>? = null
    private var started = false
    private var resumed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val vault = CameraVault(this)
        vault.ids().mapNotNullTo(cameras) { vault.read(it) }
        val wanted = savedInstanceState?.getString(EXTRA_ID) ?: intent.getStringExtra(EXTRA_ID)
        selected = cameras.indexOfFirst { it.id == wanted }
        if (selected < 0 || (savedInstanceState == null && !readArchive())) {
            finish()
            return
        }
        camera = cameras[selected]
        if (routeExplicitLaunch(savedInstanceState)) {
            finish()
            return
        }
        // A recreated activity has no verified route. Keep its selection and wait for an explicit retry.
        returning = savedInstanceState != null
        val requestedMode = savedInstanceState?.getInt(GRID_MODE) ?: intent.getIntExtra(GRID_MODE, 1)
        mode = requestedMode.takeIf(CameraGridPolicy::validMode) ?: 1
        dual = mode == 1 && camera.hasSecondLens() && savedInstanceState?.getBoolean(SHOW_BOTH, true) != false
        val initialLens = savedInstanceState?.getInt(EXTRA_LENS) ?: intent.getIntExtra(EXTRA_LENS, 0)
        lens.select(initialLens, camera.hasSecondLens())
        ui = LivePreviewUi(this)
        talk =
            PreviewTalk(this, ui, { it === camera && device && interactive }, {
                closeControls()
                setAudio(false)
            }, ::refresh)
        tools = ViewerTools(this, prefs, { active }, { selectedFrame }, route)
        tools.bind(ui)
        bindNavigation()
        bindControls()
        buildGrid()
        setContentView(ui.layout)
        ui.layout.requestApplyInsets()
    }

    private fun routeExplicitLaunch(saved: Bundle?): Boolean =
        saved == null && initialArchive == null && intent.hasExtra(EXTRA_ID) && CloudRouter.maybeStart(this, camera)

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::camera.isInitialized) return
        outState.putString(EXTRA_ID, camera.id)
        outState.putInt(EXTRA_LENS, lens.index)
        outState.putInt(GRID_MODE, mode)
        outState.putBoolean(SHOW_BOTH, dual)
    }

    fun networkError() =
        when {
            PairedRoutes.enabled(this, camera.id) -> R.string.route_lost
            HomeVpn.selected(this, camera.id) -> R.string.home_vpn_lost
            else -> R.string.camera_preview_network
        }

    private fun readArchive(): Boolean {
        if (!intent.hasExtra(EXTRA_ARCHIVE_DAY)) return true
        val day = intent.getLongExtra(EXTRA_ARCHIVE_DAY, -1)
        val channel = intent.getIntExtra(EXTRA_ARCHIVE_CHANNEL, -1)
        if (day !in 0..LocalDate.MAX.toEpochDay() || channel !in -1..LAST_CHANNEL) return false
        initialArchive = LocalDate.ofEpochDay(day)
        initialChannel = channel.takeIf { it >= 0 }
        return true
    }

    private fun bindNavigation() {
        onBackPressedDispatcher.addCallback(this) { navigateBack() }
        ui.back.setOnClickListener { navigateBack() }
        ui.focusButton.setOnClickListener {
            if (interactive) {
                if (dialog !is CameraPtzDialog) closeControls()
                setAudio(false)
                applyFocus(!focusMode)
            }
        }
        ui.modes.forEach { (value, b) -> b.setOnClickListener { select(selected, value) } }
        ui.prev.setOnClickListener { page(-1) }
        ui.next.setOnClickListener { page(1) }
        ui.lensToggle.setOnClickListener {
            if (!interactive || mode != 1) return@setOnClickListener
            if (camera.hasSecondLens()) {
                closeControls()
                release()
                dual = !dual
                buildGrid()
                open()
            } else {
                present { FrameRegionPicker(this, ui.first.region, ::selectRegion) }
            }
        }
        ui.bindRegions({ dual }, ::selectLens, ::selectRegion)
        ui.pip?.setOnClickListener { enterPip() }
        ui.retry.setOnClickListener {
            if (interactive) {
                automatic.cancel()
                open()
            }
        }
    }

    private fun bindControls() {
        ui.control.setOnClickListener { openPan() }
        ui.overlay.toggle.setOnClickListener { togglePan() }
        recovery.bind(ui, { active }, ::failedStream)
        tools.bindFeatures(ui, { device }, ::failedStream, ::openArchive)
        ui.audio.setOnClickListener { if (interactive && active.playing && !talk.active) setAudio(!audioOn) }
        ui.talk.setOnClickListener { if (talk.active) talk.close() else talk.request(camera) }
    }

    fun present(
        mute: Boolean = false,
        create: () -> AutoCloseable,
    ) {
        if (!interactive) return
        closeControls()
        automatic.cancel()
        if (mute) setAudio(false)
        dialog = create()
    }

    private fun togglePan() {
        if (!interactive || !focusMode || ui.overlay.toggle()) return
        when {
            dialog is CameraPtzDialog -> applyFocus(false)
            activeProfile()?.hasOnvif() == true -> {
                message(R.string.camera_ptz_loading)
                openPan()
            }
            else -> {
                applyFocus(false)
                openPan()
            }
        }
    }

    private fun openPan() {
        if (!ui.control.isEnabled) return
        val target = activeProfile() ?: return
        tools.halt()
        present {
            ui.overlay.selectLens(if (camera.hasSecondLens()) lens.index + 1 else null)
            CameraPtzDialog(
                this,
                target,
                ui.scroll,
                ui.controlPanel,
                ::closeControls,
                device,
                gestureSurface = selectedFrame,
                dualLens = camera.hasSecondLens() || ui.first.region.split,
                secondLens = lens.index == 1,
                overlay = ui.overlay,
                expectedSource = if (lens.index == 1) camera.secondSource else camera.firstSource,
            ).also { it.show() }
        }
    }

    private fun openArchive(
        day: LocalDate?,
        channel: Int?,
    ) {
        present {
            release()
            ui.status.setText(R.string.archive_live_paused)
            ui.showRetry(true)
            val archive =
                if (day ==
                    null
                ) {
                    DvripArchiveDialog(this, camera)
                } else {
                    DvripArchiveDialog(this, camera, day, channel)
                }
            archive.also { it.show() }
        }
    }

    fun dismissControls() = closeControls()

    private fun closeControls() {
        if (::talk.isInitialized) talk.close()
        val previous = dialog
        dialog = null
        previous?.close()
        if (previous is CameraPtzDialog) tools.refresh(false)
    }

    private fun page(delta: Int) {
        val target = CameraGridPolicy.pageTarget(cameras.size, selected, mode, delta)
        if (target >= 0) select(target, mode)
    }

    private fun select(
        index: Int,
        nextMode: Int,
    ) {
        if (!interactive || CameraGridPolicy.pageStart(cameras.size, index, nextMode) < 0) return
        if (index == selected && mode == nextMode) return
        closeControls()
        release()
        lensSelection[camera.id] = lens.index
        selected = index
        mode = nextMode
        camera = cameras[index]
        lens.select(lensSelection[camera.id] ?: 0, camera.hasSecondLens())
        for (stream in listOf(primary, secondary)) {
            stream.quality = null
            stream.compatible = false
            stream.clearFailure()
        }
        dual = mode == 1 && camera.hasSecondLens()
        buildGrid()
        open()
    }

    private fun buildGrid() {
        automatic.cancel()
        ui.buildGrid(cameras, selected, mode, dual) { select(it, mode) }
        if (!camera.hasSecondLens()) {
            ui.first.selectRegion(FrameRegionPicker.load(this, camera.id))
        }
        refresh()
    }

    private fun activeProfile() = profile(active)

    private fun profile(stream: LiveCameraStream) =
        stream.quality ?: if (stream === secondary) camera.secondLens() else camera

    fun refresh() {
        if (!::ui.isInitialized) return
        updateLensSelection()
        updateDeviceActions()
        recovery.update(ui, active, failedStream(), talk.active)
        tools.refresh(dialog is CameraPtzDialog)
    }

    private fun updateLensSelection() {
        val full = !focusMode && !isInPictureInPictureMode && mode == 1
        if (!camera.hasSecondLens()) {
            ui.presentRegion(ui.first.region, full)
            return
        }
        ui.presentLenses(dual, full, lens.index, primary.rendered, secondary.rendered)
    }

    private fun updateDeviceActions() {
        ui.deviceControls(device, dual)
        val target = activeProfile()
        ui.quality.isEnabled = target?.hasOnvif() == true && !talk.active
        ui.panControls(target != null && (target.hasOnvif() || device), active.ready)
        ui.audio.isEnabled = !talk.active && active.playing
        ui.pip?.isEnabled = active.rendered && !dual && mode == 1
    }

    private fun selectRegion(next: FrameRegion) {
        if (!interactive || mode != 1 || camera.hasSecondLens()) return
        if (next == ui.first.region) return
        closeControls()
        tools.halt()
        try {
            primary.selectRegion(ui.first, next)
            FrameRegionPicker.save(this, camera.id, next)
        } catch (_: RuntimeException) {
            FrameRegionPicker.forget(this, camera.id)
            stopWith(R.string.frame_unavailable)
            ui.first.selectRegion(FrameRegion.FULL)
        }
        refresh()
    }

    private fun selectLens(index: Int) {
        if (!interactive || !dual || index == lens.index) return
        val stream = if (index == 1) secondary else primary
        if (!stream.rendered) return
        closeControls()
        setAudio(false)
        if (lens.select(index, true)) {
            clearOverlays()
            refresh()
        }
    }

    private fun failedStream(): LiveCameraStream? {
        val candidates = if (dual) listOf(active, primary, secondary) else listOf(active)
        return candidates.firstOrNull { it.lastFailure != null && !it.playing }
    }

    fun tryStream(
        stream: LiveCameraStream,
        next: CameraProfile?,
        expected: Network,
    ) {
        val other = if (stream === primary) profile(secondary) else profile(primary)
        val invalid = next != null && RecoveredProfile.merge(camera, next, stream.index) == null
        when {
            invalid || next != null && other?.endpoint == next.endpoint -> message(R.string.quality_failed)
            expected != CameraReachability.network(this, camera) -> message(networkError())
            else -> {
                closeControls()
                setAudio(false)
                if (stream === active) tools.halt()
                stream.close()
                stream.quality = next
                // A failed single stream releases both the network watch and the playback lease.
                // Reacquire both for the selected lens without restarting a healthy sibling.
                open(expected, setOf(stream.index))
            }
        }
    }

    fun savedStream(
        owner: CameraProfile,
        result: CameraProfile,
    ) {
        val slot = cameras.indexOfFirst { it.id == result.id }
        if (slot >= 0) cameras[slot] = result
        if (owner === camera) camera = result
    }

    fun message(
        @StringRes id: Int,
    ) = Toast.makeText(this, id, Toast.LENGTH_SHORT).show()

    override fun onStart() {
        super.onStart()
        started = true
        if (!::ui.isInitialized || isFinishing || initialArchive != null) return
        val expected = resumeNetwork
        val allowed = resumeStreams
        resumeNetwork = null
        resumeStreams = null
        // Retry only previously rendered streams on their original network, never a failed login.
        if (returning && expected == null) {
            if (!ui.retry.isEnabled) ui.status.setText(R.string.camera_preview_paused)
            ui.showRetry(true)
        } else {
            open(expected, allowed)
        }
    }

    private fun open(
        expected: Network? = route.network,
        allowed: Set<Int>? = null,
    ) {
        if (!started) return
        if (lease == null) lease = PlaybackAdmission.shared.tryAcquire(PlaybackKind.FULLSCREEN)
        if (lease == null) {
            ui.status.setText(R.string.playback_resources_busy)
            ui.showRetry(true)
            return
        }
        try {
            val current = route.watch(camera, expected)
            if (current == null) {
                stopWith(networkError())
                return
            }
            val streams = if (dual) listOf(primary, secondary) else listOf(active)
            showMissing(streams, allowed)
            for (stream in streams) {
                if (allowed != null && stream.index !in allowed) continue
                if (!stream.playing && route.network == current) startStream(stream, current)
            }
            refresh()
        } catch (_: SecurityException) {
            stopWith(networkError())
        } catch (_: IllegalStateException) {
            stopWith(networkError())
        }
    }

    private fun showMissing(
        streams: List<LiveCameraStream>,
        allowed: Set<Int>?,
    ) {
        ui.showRetry(allowed != null && streams.any { !it.playing && it.index !in allowed })
    }

    private fun startStream(
        stream: LiveCameraStream,
        network: Network,
    ) {
        val frame = if (dual && stream === secondary) ui.second else ui.first
        val target = profile(stream)
        if (frame != null && target != null) {
            stream.open(frame, target, network, dual)
        } else {
            failed(stream, networkError())
        }
    }

    override fun failed(
        stream: LiveCameraStream,
        message: Int,
    ) {
        automatic.failed(stream, message, route.network)
        if (active === stream) tools.halt()
        if (!dual) {
            stopWith(message)
            return
        }
        if (active === stream) {
            closeControls()
            setAudio(false)
        }
        stream.close()
        ui.lensFailure(stream === secondary, message, started)
        if (active === stream && started && resumed) this.message(R.string.live_lens_unavailable)
        refresh()
    }

    override fun streaming(stream: LiveCameraStream) {
        automatic.ready(stream)
        prefs.restored()
        ui.playbackState(dual && stream === secondary, talk.active, true)
        refresh()
    }

    override fun buffering(stream: LiveCameraStream) {
        if (stream === active) {
            if (dialog is CameraPtzDialog) closeControls()
            tools.halt()
            refresh()
        }
        ui.playbackState(dual && stream === secondary, talk.active, false)
    }

    override fun audioUnavailable(stream: LiveCameraStream) {
        if (active === stream && audioOn) {
            setAudio(false)
            message(R.string.audio_unavailable)
        }
    }

    private fun setAudio(enabled: Boolean) {
        audioOn = false
        primary.audio(false)
        secondary.audio(false)
        audioOn = enabled && active.playing
        if (audioOn) active.audio(true)
        if (::ui.isInitialized) ui.audioState(audioOn)
    }

    fun routeLost(lost: Network? = route.network) {
        val shown = listOf(primary, secondary).filter(automatic::resumable).map { it.index }.toSet()
        automatic.cancel()
        stopWith(networkError())
        if (shown.isEmpty()) return
        val next = approvedAlternative(this, camera, lost)
        if (interactive && prefs.automatic && next != null) open(next, shown) else prefs.notifyLoss()
    }

    private fun stopWith(
        @StringRes message: Int,
    ) {
        closeControls()
        release()
        if (focusMode && !isInPictureInPictureMode) applyFocus(false)
        ui.status.setText(message)
        ui.showRetry(started)
        if (isInPictureInPictureMode) finish()
    }

    private fun release() {
        tools.halt()
        route.close()
        runCatching { setAudio(false) }
        secondary.close()
        primary.close()
        lease?.close()
        lease = null
        refresh()
    }

    private fun updateSystemBars() = previewSystemBars(ui, focusMode, resumed)

    private fun applyFocus(focused: Boolean) {
        (dialog as? CameraPtzDialog)?.focusLost()
        focusMode = focused
        ui.showFocus(focused, resumed)
        refresh()
        updateSystemBars()
    }

    private fun enterPip() {
        if (!PreviewLayoutPolicy.canEnterPip(
                mode,
                dual,
                interactive,
                active.rendered,
                pipRequested || isInPictureInPictureMode,
            )
        ) {
            return
        }
        closeControls()
        setAudio(false)
        tools.halt()
        pipRequested = true
        if (!runCatching { requestPreviewPip(ui, active) }.getOrDefault(false)) {
            pipRequested = false
            ui.status.setText(R.string.camera_pip_unavailable)
        }
    }

    override fun onPictureInPictureModeChanged(
        inPip: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(inPip, newConfig)
        pipRequested = false
        if (!::ui.isInitialized) return
        ui.arrange(newConfig, mode, dual)
        applyFocus(false)
        closeControls()
        setAudio(false)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::ui.isInitialized) {
            (dialog as? CameraPtzDialog)?.focusLost()
            ui.arrange(newConfig, mode, dual)
            updateSystemBars()
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        // Android can split pointers across the video and the floating keypad.
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && dialog is CameraPtzDialog) {
            (dialog as CameraPtzDialog).focusLost()
            return true
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) (dialog as? CameraPtzDialog)?.focusLost()
        if (hasFocus && ::ui.isInitialized) updateSystemBars()
    }

    private fun navigateBack() {
        when {
            focusMode && !isInPictureInPictureMode -> applyFocus(false)
            dialog is CameraPtzDialog -> closeControls()
            else -> finish()
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (!::ui.isInitialized) return
        updateSystemBars()
        val day = initialArchive ?: return
        if (interactive) {
            initialArchive = null
            if (CameraObservationService.blocksArchive(camera.id, camera.host())) {
                ui.status.setText(R.string.feed_conflict)
                ui.showRetry(true)
            } else {
                openArchive(day, initialChannel)
            }
        }
    }

    private fun clearOverlays() {
        tools.halt()
        ui.first.clearAnalysisOverlay()
        ui.second?.clearAnalysisOverlay()
    }

    override fun onPause() {
        resumed = false
        automatic.cancel()
        if (::ui.isInitialized) {
            clearOverlays()
            closeControls()
            setAudio(false)
            ui.cancelReveal()
            updateSystemBars()
        }
        super.onPause()
    }

    override fun onStop() {
        returning = true
        val streams = listOf(primary, secondary).filter { it.rendered }.map { it.index }.toSet()
        resumeNetwork = route.network.takeIf { streams.isNotEmpty() }
        resumeStreams = streams
        started = false
        if (::ui.isInitialized) {
            talk.clearPending()
            release()
            if (resumeNetwork == null && !ui.retry.isEnabled) ui.status.setText(R.string.camera_preview_paused)
        }
        super.onStop()
    }
}
