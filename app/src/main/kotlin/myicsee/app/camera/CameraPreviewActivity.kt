package myicsee.app.camera

import android.content.res.Configuration
import android.net.Network
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityManager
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
        private const val SHOW_BOTH = "show_both"
        const val EXTRA_QUICK_TOOL = "quick_tool"
        const val EXTRA_QUICK_ARCHIVE = "quick_archive"
        const val EXTRA_ARCHIVE_DAY = "archive_day"
        const val EXTRA_ARCHIVE_CHANNEL = "archive_channel"
        private const val LAST_CHANNEL = 63
    }

    private val cameras = mutableListOf<CameraProfile>()
    lateinit var camera: CameraProfile
        private set
    private lateinit var ui: LivePreviewUi
    private val navigation by lazy { CameraNavigation(this, ui.overlay.stage, ui.prev, ui.next) }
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
    private var pendingTool: PendingShortcut? = null
    private var quickArchive = false
    private var initialArchive: LocalDate? = null
    private var initialChannel: Int? = null
    private var initialSecond: Int? = null
    private var switching: android.app.AlertDialog? = null
    private var selected = -1
    private var dual = false
    private var audioOn = false
    private val recovery = PreviewRecovery(this, route)
    private val automatic = AutoPlayback(this, prefs, recovery::rememberStream)
    private lateinit var tools: ViewerTools
    private var focusMode = false
    private var touching = false
    private var idleTimerPending = false
    private val accessibility by lazy { getSystemService(AccessibilityManager::class.java) }
    private val accessibilityChanged = AccessibilityManager.AccessibilityStateChangeListener { refreshIdle(true) }
    private val idleTimer = Runnable {
        idleTimerPending = false
        if (!touching && idleAllowed()) {
            ui.idleHeader(true)
            updateNavigation()
        }
    }
    private var pipRequested = false
    private var returning = false
    private var resumeNetwork: Network? = null
    private var resumeStreams: Set<Int>? = null
    private var started = false
    private var resumed = false
    private var handingOff = false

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
        quickArchive = savedInstanceState == null && initialArchive == null &&
            intent.getBooleanExtra(EXTRA_QUICK_ARCHIVE, false)
        if (savedInstanceState == null && !quickArchive && initialArchive == null) {
            val requestedLens = intent.getIntExtra(EXTRA_LENS, 0)
            val shortcut = CameraShortcut.read(
                intent.getStringExtra(EXTRA_QUICK_TOOL), requestedLens,
                camera.hasOnvif(), camera.hasSecondLens(),
            )
            if (shortcut != null) {
                pendingTool = PendingShortcut(shortcut, camera.id, requestedLens, android.os.SystemClock.elapsedRealtime())
            }
        }
        if (routeExplicitLaunch(savedInstanceState)) {
            finish()
            return
        }
        // A recreated activity has no verified route. Keep its selection and wait for an explicit retry.
        returning = savedInstanceState != null
        dual = camera.hasSecondLens() && savedInstanceState?.getBoolean(SHOW_BOTH, true) != false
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
        saved == null && pendingTool == null && !quickArchive && initialArchive == null && intent.hasExtra(EXTRA_ID) && CloudRouter.maybeStart(this, camera)

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::camera.isInitialized) return
        outState.putString(EXTRA_ID, camera.id)
        outState.putInt(EXTRA_LENS, lens.index)
        outState.putBoolean(SHOW_BOTH, dual)
    }

    fun networkError() =
        when {
            !localAccessGranted(this) -> R.string.lan_needed
            PairedRoutes.enabled(this, camera.id) -> R.string.route_lost
            HomeVpn.selected(this, camera.id) -> R.string.home_vpn_lost
            else -> R.string.camera_preview_network
        }

    private fun readArchive(): Boolean {
        if (!intent.hasExtra(EXTRA_ARCHIVE_DAY)) return true
        val day = intent.getLongExtra(EXTRA_ARCHIVE_DAY, -1)
        val channel = intent.getIntExtra(EXTRA_ARCHIVE_CHANNEL, -1)
        if (day !in 0..LocalDate.MAX.toEpochDay() || channel !in -1..LAST_CHANNEL) return false
        val second = intent.getIntExtra(EventArchiveLink.SECOND_OF_DAY, -1)
        if (second !in -1..86399 || day > LocalDate.of(9999, 12, 31).toEpochDay()) return false
        initialSecond = second.takeIf { it >= 0 }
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
                applyFocus(!focusMode)
            }
        }
        ui.prev.setOnClickListener { if (!talk.active && dialog == null) page(-1) }
        ui.next.setOnClickListener { if (!talk.active && dialog == null) page(1) }
        ui.lensToggle.setOnClickListener {
            if (!interactive) return@setOnClickListener
            if (camera.hasSecondLens()) {
                if (confirmChange { ui.lensToggle.performClick() }) return@setOnClickListener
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

    private fun confirmChange(action: () -> Unit): Boolean {
        if (!tools.recording) return false
        if (switching != null) return true
        (dialog as? CameraPtzDialog)?.focusLost()
        val previous = camera
        switching = android.app.AlertDialog.Builder(this)
            .setMessage(R.string.clip_change)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.clip_change_ok) { _, _ ->
                if (interactive && previous === camera) {
                    tools.stopRecording()
                    action()
                }
            }.create().apply {
                setOnDismissListener { switching = null }
                show()
            }
        return true
    }

    private fun bindControls() {
        ui.control.setOnClickListener { openPan() }
        ui.configuration.setOnClickListener {
            if (device && !cameraCommand(CameraCommand.CONFIGURE)) {
                if (interactive && !talk.active) ui.settings.performClick()
            }
        }
        ui.overlay.toggle.setOnClickListener { togglePan() }
        recovery.bind(ui, { active }, ::failedStream)
        tools.bindFeatures(ui, { device }, ::failedStream, ::openArchive)
        ui.audio.setOnClickListener { if (interactive && active.playing && !talk.active) setAudio(!audioOn) }
        ui.talk.setOnClickListener {
            if (talk.active) talk.close()
            else if (!cameraCommand(CameraCommand.TALK)) talk.request(camera)
        }
    }

    /** Stop the previous decoder before the camera hands off to its native player. */
    fun cameraCommand(command: CameraCommand, cue: ArchiveCue? = null): Boolean {
        if (handingOff || !interactive) return true
        if (!SdkEntry.enabled || CloudProvider.AVAILABLE || focusMode ||
            (!device && command != CameraCommand.PAN && command != CameraCommand.ARCHIVE)) return false
        if (talk.active || recording) {
            if (command == CameraCommand.CONFIGURE || command == CameraCommand.CONNECTION) {
                message(R.string.sdk25_wait)
                return true
            }
            return false
        }
        if (!SdkEntry.dispatch(this, camera, lens.index, command, cue)) return false
        handingOff = true
        closeControls()
        rememberRendered()
        release()
        return true
    }

    fun present(
        mute: Boolean = false,
        create: () -> AutoCloseable,
    ) {
        if (!interactive) return
        closeControls()
        cancelRecovery(active)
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
        if (!ui.control.isEnabled || cameraCommand(CameraCommand.PAN)) return
        val target = activeProfile() ?: return
        tools.clearGestures()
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
                lensState = { PtzLensState(camera.hasSecondLens(), dual, primary.rendered, secondary.rendered, ui.first.region.split) },
            ).also { it.show() }
        }
    }

    private fun openArchive(
        day: LocalDate?,
        channel: Int?,
        second: Int?,
    ) {
        if (confirmChange { openArchive(day, channel, second) }) return
        val cue = day?.let { ArchiveCue.from(it.toEpochDay(), second, channel) }
        if ((day == null || cue != null) && cameraCommand(CameraCommand.ARCHIVE, cue)) return
        present {
            // Neither lens may start another RTSP session while the archive owns the device.
            automatic.cancel()
            release()
            ui.status.setText(R.string.archive_live_paused)
            ui.showRetry(true, fromArchive = true)
            ui.scroll.scrollTo(0, 0)
            val archive =
                if (day == null) {
                    DvripArchiveDialog(this, camera)
                } else {
                    DvripArchiveDialog(this, camera, day, channel, second)
                }
            archive.also { it.show() }
        }
    }

    val recording get() = tools.recording

    fun cancelRecovery(stream: LiveCameraStream) = automatic.cancel(stream.index)

    fun dismissControls() = closeControls()

    private fun closeControls() {
        if (::talk.isInitialized) talk.close()
        val previous = dialog
        dialog = null
        previous?.close()
        if (previous is CameraPtzDialog) tools.refresh(false)
    }

    private fun page(delta: Int) {
        val target = selected + delta
        if (target in cameras.indices) select(target)
    }

    private fun select(index: Int) {
        if (!interactive || index !in cameras.indices || index == selected) return
        if (confirmChange { select(index) }) return
        closeControls()
        release()
        lensSelection[camera.id] = lens.index
        selected = index
        camera = cameras[index]
        lens.select(lensSelection[camera.id] ?: 0, camera.hasSecondLens())
        for (stream in listOf(primary, secondary)) {
            stream.quality = null
            stream.compatible = false
            stream.clearFailure()
        }
        dual = camera.hasSecondLens()
        buildGrid()
        open()
    }

    private fun buildGrid() {
        automatic.cancel()
        ui.buildGrid(cameras, selected, dual)
        for (frame in listOfNotNull(ui.first, ui.second)) frame.zoom.page = { delta ->
            if (interactive && frame === selectedFrame && dialog == null && switching == null &&
                !talk.active && !recording && active.ready && !ui.overlay.toggle.isSelected) page(delta)
        }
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
        refreshIdle()
        updateNavigation()
    }

    private fun idleAllowed(): Boolean =
        focusMode && interactive && hasWindowFocus() && ui.layout.isInTouchMode &&
            accessibility?.isEnabled == false && ui.canHideHeader && active.ready &&
            (!dual || (primary.ready && secondary.ready)) && dialog == null && switching == null &&
            !talk.active && !recording && !tools.analysisActive

    private fun cancelIdleTimer() {
        if (idleTimerPending) ui.layout.removeCallbacks(idleTimer)
        idleTimerPending = false
    }

    private fun refreshIdle(reveal: Boolean = false) {
        if (!::ui.isInitialized) return
        val allowed = idleAllowed()
        if (reveal || !allowed) {
            cancelIdleTimer()
            if (ui.controlsHidden) {
                ui.idleHeader(false)
                updateNavigation()
            }
        }
        if (allowed && !touching && !ui.controlsHidden && !idleTimerPending) {
            idleTimerPending = ui.layout.postDelayed(idleTimer, 4_000L)
        }
    }

    private fun updateNavigation() {
        navigation.display(selected, cameras.size, focusMode && !ui.controlsHidden && interactive && dialog == null &&
            !ui.overlay.toggle.isSelected && !talk.active && !recording && active.ready)
    }

    private fun updateLensSelection() {
        val full = !focusMode && !isInPictureInPictureMode
        if (!camera.hasSecondLens()) {
            ui.presentRegion(ui.first.region, full)
            return
        }
        ui.presentLenses(dual, full, lens.index, primary.rendered, secondary.rendered)
    }

    private fun updateDeviceActions() {
        ui.deviceControls(device, dual)
        val target = activeProfile()
        ui.quality.isEnabled = target?.hasOnvif() == true && !talk.active && !tools.recording
        ui.panControls(target != null && (target.hasOnvif() || device), active.ready)
        ui.audio.isEnabled = !talk.active && active.playing
        ui.pip?.isEnabled = active.rendered && !dual
    }

    private fun selectRegion(next: FrameRegion) {
        if (!interactive || camera.hasSecondLens()) return
        if (next == ui.first.region) return
        if (confirmChange { selectRegion(next) }) return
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
        if (confirmChange { selectLens(index) }) return
        closeControls()
        setAudio(false)
        tools.halt()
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
                if (stream === active) {
                    closeControls()
                    setAudio(false)
                    tools.halt()
                } else if (dialog is CameraQualityDialog || dialog is StreamRepairDialog || dialog is StreamEditor) {
                    closeControls()
                }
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
        if (!::ui.isInitialized || isFinishing || quickArchive || initialArchive != null) return
        resumePlayback()
    }

    private fun resumePlayback() {
        if (!returning && !handingOff && lease == null && pendingTool == null && LiveContinuation.requested(intent)) {
            val transfer = LiveContinuation.take(intent)
            val target = activeProfile()
            if (target == null) transfer?.close() else lease = transfer?.claim(this, target, lens.index, active)
            if (lease == null || transfer == null) {
                ui.status.setText(R.string.stream28_retry)
                ui.showRetry(true)
            } else {
                open(transfer.link.network)
            }
            return
        }
        val expected = resumeNetwork
        val allowed = resumeStreams
        val needVerifiedStream = returning || handingOff
        handingOff = false
        resumeNetwork = null
        resumeStreams = null
        // Retry only previously rendered streams on their original network, never a failed login.
        if (needVerifiedStream && expected == null) {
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
            pendingTool = null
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
        if (stream === active) pendingTool = null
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
        prefs.restored(stream.index)
        ui.playbackState(dual && stream === secondary, talk.active, true)
        refresh()
        if (stream === active) openRequestedTool()
    }

    private fun openRequestedTool() {
        val pending = pendingTool ?: return
        if (!interactive || !active.ready) return
        pendingTool = null
        if (focusMode || dialog != null || talk.active || recording) return
        val chosen = pending.take(camera.id, lens.index, active.index, android.os.SystemClock.elapsedRealtime())
        when (chosen) {
            CameraShortcut.PAN -> if (ui.control.isEnabled) openPan()
            CameraShortcut.LIGHT -> if (device && ui.light.isEnabled) ui.light.performClick()
            null -> Unit
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        pendingTool = null
    }

    override fun buffering(stream: LiveCameraStream) {
        if (stream === active) {
            if (dialog is CameraPtzDialog) closeControls()
            tools.clearGestures()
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
        if (interactive && prefs.automatic && next != null) open(next, shown) else shown.forEach(prefs::notifyLoss)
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
        pendingTool = null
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
        updateNavigation()
        refresh()
        updateSystemBars()
    }

    private fun enterPip() {
        if (confirmChange { enterPip() }) return
        if (!PreviewLayoutPolicy.canEnterPip(
                1,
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
        ui.arrange(newConfig, dual)
        applyFocus(false)
        closeControls()
        setAudio(false)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::ui.isInitialized) {
            (dialog as? CameraPtzDialog)?.focusLost()
            ui.arrange(newConfig, dual)
            refreshIdle(true)
            updateSystemBars()
        }
    }

    // Remote keys change only the local view. Never map a key repeat to motor or microphone commands.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (interactive && ::ui.isInitialized && dialog !is CameraPtzDialog && !talk.active) {
            when (keyCode) {
                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                    if (event.repeatCount == 0) page(if (keyCode == KeyEvent.KEYCODE_CHANNEL_UP) 1 else -1)
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    if (event.repeatCount == 0) ui.focusButton.performClick()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> if (focusMode && dual) {
                    if (event.repeatCount == 0) selectLens(if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) 0 else 1)
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) refreshIdle(true)
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_HOVER_MOVE || event.actionMasked == MotionEvent.ACTION_SCROLL) {
            refreshIdle(true)
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            touching = true
            cancelIdleTimer()
        }
        // Android can split pointers across the video and the floating keypad.
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && dialog is CameraPtzDialog) {
            (dialog as CameraPtzDialog).focusLost()
            return true
        }
        val handled = super.dispatchTouchEvent(event)
        // Restore after dispatch. The revealing touch must never press a newly visible button.
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            touching = false
            refreshIdle(true)
        }
        return handled
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus && ::talk.isInitialized) talk.focusLost()
        if (!hasFocus) (dialog as? CameraPtzDialog)?.focusLost()
        if (!hasFocus) touching = false
        refreshIdle(true)
        if (hasFocus && ::ui.isInitialized) updateSystemBars()
    }

    private fun navigateBack() {
        when {
            focusMode && !isInPictureInPictureMode -> applyFocus(false)
            dialog is CameraPtzDialog -> closeControls()
            ::ui.isInitialized && ui.collapseActions() -> Unit
            else -> {
                if (::tools.isInitialized) tools.clearGestures()
                finish()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (!::ui.isInitialized) return
        accessibility?.addAccessibilityStateChangeListener(accessibilityChanged)
        refreshIdle(true)
        // Multi-window may skip onStop/onStart, even when the SDK opened before the first frame.
        if (handingOff && !isFinishing) resumePlayback()
        updateSystemBars()
        if (quickArchive) {
            // The archive must own the first session, without a speculative live connection.
            if (interactive) {
                quickArchive = false
                openArchive(null, null, null)
            }
            return
        }
        openRequestedTool()
        val day = initialArchive ?: return
        if (interactive) {
            initialArchive = null
            openArchive(day, initialChannel, initialSecond)
        }
    }

    private fun clearOverlays() {
        tools.halt()
        ui.first.clearAnalysisOverlay()
        ui.second?.clearAnalysisOverlay()
    }

    override fun onPause() {
        pendingTool = null
        resumed = false
        switching?.dismiss()
        automatic.cancel()
        if (::ui.isInitialized) {
            accessibility?.removeAccessibilityStateChangeListener(accessibilityChanged)
            touching = false
            refreshIdle(true)
            clearOverlays()
            closeControls()
            setAudio(false)
            ui.cancelReveal()
            updateSystemBars()
        }
        super.onPause()
    }

    private fun rememberRendered() {
        val streams = listOf(primary, secondary).filter { it.rendered }.map { it.index }.toSet()
        resumeNetwork = route.network.takeIf { streams.isNotEmpty() }
        resumeStreams = streams
    }

    override fun onStop() {
        returning = true
        if (!handingOff) rememberRendered()
        started = false
        if (::ui.isInitialized) {
            talk.clearPending()
            release()
            if (resumeNetwork == null && !ui.retry.isEnabled) ui.status.setText(R.string.camera_preview_paused)
        }
        super.onStop()
    }
}
