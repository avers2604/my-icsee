package myicsee.app.camera

import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.graphics.Rect
import android.net.Network
import android.os.Build
import android.os.Bundle
import android.view.WindowInsets
import android.view.WindowInsetsController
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
        const val EXTRA_ARCHIVE_DAY = "archive_day"
        const val EXTRA_ARCHIVE_CHANNEL = "archive_channel"
        private const val LAST_CHANNEL = 63
    }

    private val cameras = mutableListOf<CameraProfile>()
    private lateinit var camera: CameraProfile
    private lateinit var ui: LivePreviewUi
    private lateinit var talk: PreviewTalk
    private val route = PreviewRoute(this) { stopWith(R.string.camera_preview_network) }
    private val primary = LiveCameraStream(0, this)
    private val secondary = LiveCameraStream(1, this)
    private val lens = ActiveLens()
    private val active get() = if (lens.index == 1) secondary else primary
    private val device get() = lens.allowsDeviceCommands(dual)
    private val interactive get() = started && resumed && !isFinishing && !pipRequested && !isInPictureInPictureMode
    private var lease: PlaybackAdmission.Lease? = null
    private var dialog: AutoCloseable? = null
    private var initialArchive: LocalDate? = null
    private var initialChannel: Int? = null
    private var selected = -1
    private var mode = 1
    private var dual = false
    private var audioOn = false
    private var focusMode = false
    private var pipRequested = false
    private var returning = false
    private var resumeNetwork: Network? = null
    private var started = false
    private var resumed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val vault = CameraVault(this)
        vault.ids().mapNotNullTo(cameras) { vault.read(it) }
        val wanted = intent.getStringExtra(EXTRA_ID)
        selected = cameras.indexOfFirst { it.id == wanted }
        if (selected < 0 || !readArchive()) {
            finish()
            return
        }
        camera = cameras[selected]
        mode = intent.getIntExtra("camera_grid_mode", 1).takeIf(CameraGridPolicy::validMode) ?: 1
        dual = mode == 1 && camera.hasSecondLens()
        ui = LivePreviewUi(this)
        talk =
            PreviewTalk(this, ui, { it === camera && device && interactive }, {
                closeControls()
                setAudio(false)
            }, ::refresh)
        bindNavigation()
        bindControls()
        buildGrid()
        setContentView(ui.layout)
        ui.layout.requestApplyInsets()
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
                closeControls()
                setAudio(false)
                applyFocus(!focusMode)
            }
        }
        ui.modes.forEach { (value, b) -> b.setOnClickListener { select(selected, value) } }
        ui.prev.setOnClickListener { page(-1) }
        ui.next.setOnClickListener { page(1) }
        ui.lensToggle.setOnClickListener {
            if (interactive && camera.hasSecondLens() && mode == 1) {
                closeControls()
                release()
                dual = !dual
                buildGrid()
                open()
            }
        }
        ui.firstSelect.setOnClickListener { selectLens(0) }
        ui.secondSelect.setOnClickListener { selectLens(1) }
        ui.pip?.setOnClickListener { enterPip() }
        ui.retry.setOnClickListener { if (interactive) open() }
    }

    private fun bindControls() {
        ui.control.setOnClickListener { openPan() }
        ui.quality.setOnClickListener { chooseQuality() }
        ui.light.setOnClickListener {
            if (device) present { DvripLightingDialog(this, camera).also { it.show() } }
        }
        ui.ai.setOnClickListener {
            if (device) present(mute = true) { TrackingSheet(this, camera, true).also { it.show() } }
        }
        ui.archive.setOnClickListener { openArchive(null, null) }
        ui.events.setOnClickListener {
            present(mute = true) { CameraEventsDialog(this, camera, ::openArchive).also { it.show() } }
        }
        ui.zones.setOnClickListener {
            present(mute = true) { CameraZoneDialog(this, camera, lens.index).also { it.show() } }
        }
        ui.settings.setOnClickListener {
            present { CameraDiagnosticsDialog(this, camera).also { it.show() } }
        }
        ui.audio.setOnClickListener { if (interactive && active.playing && !talk.active) setAudio(!audioOn) }
        ui.talk.setOnClickListener { if (talk.active) talk.close() else talk.request(camera) }
    }

    private inline fun present(
        mute: Boolean = false,
        create: () -> AutoCloseable,
    ) {
        if (!interactive) return
        closeControls()
        if (mute) setAudio(false)
        dialog = create()
    }

    private fun openPan() {
        val target = activeProfile() ?: return
        present {
            CameraPtzDialog(this, target, ui.scroll, ui.controlPanel, ::closeControls, device).also { it.show() }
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

    private fun closeControls() {
        if (::talk.isInitialized) talk.close()
        val previous = dialog
        dialog = null
        previous?.close()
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
        selected = index
        mode = nextMode
        camera = cameras[index]
        primary.quality = null
        secondary.quality = null
        dual = mode == 1 && camera.hasSecondLens()
        buildGrid()
        open()
    }

    private fun buildGrid() {
        lens.reset()
        ui.buildGrid(cameras, selected, mode, dual) { select(it, mode) }
        refresh()
    }

    private fun activeProfile() = if (lens.index == 1) camera.secondLens() else camera

    private fun profile(stream: LiveCameraStream) =
        stream.quality ?: if (stream === secondary) camera.secondLens() else camera

    private fun refresh() {
        if (!::ui.isInitialized) return
        updateLensSelection()
        updateDeviceActions()
    }

    private fun updateLensSelection() {
        val visible = dual && !focusMode && !isInPictureInPictureMode
        ui.lensControls.visible(visible)
        ui.firstSelect.isEnabled = visible && lens.index != 0
        ui.secondSelect.isEnabled = visible && secondary.rendered && lens.index != 1
        ui.firstSelect.isSelected = lens.index == 0
        ui.secondSelect.isSelected = lens.index == 1
        ui.firstSelect.setText(if (lens.index == 0) R.string.lens_first_active else R.string.lens_select_first)
        ui.secondSelect.setText(if (lens.index == 1) R.string.lens_second_active else R.string.lens_select_second)
    }

    private fun updateDeviceActions() {
        ui.light.isEnabled = device
        ui.ai.isEnabled = device
        ui.talk.isEnabled = device
        ui.light.contentDescription = getString(if (dual) R.string.player_lens_light else R.string.player_light)
        ui.ai.setText(if (dual) R.string.player_lens_ai else R.string.player_ai)
        val target = activeProfile()
        ui.quality.isEnabled = target?.hasOnvif() == true && !talk.active
        ui.control.visible(target != null && (target.hasOnvif() || device))
        ui.audio.isEnabled = !talk.active && active.playing
        ui.pip?.isEnabled = primary.rendered && !dual && mode == 1
    }

    private fun selectLens(index: Int) {
        if (!interactive || !dual || index == lens.index) return
        if (index == 1 && !secondary.rendered) return
        closeControls()
        setAudio(false)
        if (lens.select(index, true)) {
            clearOverlays()
            refresh()
        }
    }

    private fun chooseQuality() {
        val anchor = activeProfile()?.takeIf { it.hasOnvif() } ?: return
        val owner = camera
        val stream = active
        val current = profile(stream) ?: return
        val source = if (stream === secondary) owner.secondSource else owner.firstSource
        present(mute = true) {
            CameraQualityDialog(this, anchor, current, source) { result ->
                if (interactive && camera === owner && active === stream) {
                    dialog = null
                    applyQuality(stream, result)
                }
            }.also { it.show() }
        }
    }

    private fun applyQuality(
        stream: LiveCameraStream,
        result: CameraProfile,
    ) {
        val other = if (stream === primary) profile(secondary) else profile(primary)
        val current = route.network
        when {
            other?.endpoint == result.endpoint -> message(R.string.quality_failed)
            current == null ||
                current !=
                CameraReachability.network(
                    this,
                    result,
                )
            -> message(R.string.camera_preview_network)
            else -> {
                setAudio(false)
                stream.quality = result
                stream.close()
                startStream(stream, current)
                refresh()
            }
        }
    }

    private fun message(
        @StringRes id: Int,
    ) = Toast.makeText(this, id, Toast.LENGTH_SHORT).show()

    override fun onStart() {
        super.onStart()
        started = true
        if (!::ui.isInitialized || isFinishing || initialArchive != null) return
        val expected = resumeNetwork
        resumeNetwork = null
        // Resume only a previously rendered session on its original network.
        if (returning && expected == null) ui.showRetry(true) else open(expected)
    }

    private fun open(expected: Network? = route.network) {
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
                stopWith(R.string.camera_preview_network)
                return
            }
            ui.showRetry(false)
            if (!primary.playing) startStream(primary, current)
            if (dual && !secondary.playing && route.network == current) startStream(secondary, current)
            refresh()
        } catch (_: RuntimeException) {
            stopWith(R.string.camera_preview_failed)
        }
    }

    private fun startStream(
        stream: LiveCameraStream,
        network: Network,
    ) {
        val frame = if (stream === secondary) ui.second else ui.first
        val target = profile(stream)
        if (frame != null && target != null) {
            stream.open(frame, target, network, dual)
        } else {
            failed(stream, R.string.camera_preview_network)
        }
    }

    override fun failed(
        stream: LiveCameraStream,
        message: Int,
    ) {
        if (!dual) {
            stopWith(message)
            return
        }
        if (active === stream) {
            closeControls()
            setAudio(false)
            lens.reset()
        }
        stream.close()
        if (stream === secondary) {
            ui.secondStatus?.text = getString(R.string.second_lens_failed, getString(message))
        } else {
            ui.status.setText(message)
        }
        ui.showRetry(started)
        refresh()
    }

    override fun streaming(stream: LiveCameraStream) {
        if (stream === secondary) {
            ui.secondStatus?.setText(R.string.second_lens_live)
        } else if (!talk.active) {
            ui.status.setText(R.string.audio_preview_live)
        }
        refresh()
    }

    override fun buffering(stream: LiveCameraStream) {
        if (stream === secondary) {
            ui.secondStatus?.setText(R.string.camera_preview_connecting)
        } else if (!talk.active) {
            ui.status.setText(R.string.camera_preview_connecting)
        }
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
        if (::ui.isInitialized) {
            ui.audio.isSelected = audioOn
            ui.audio.setText(if (audioOn) R.string.audio_disable else R.string.quick_listen)
            ui.audio.contentDescription = getString(if (audioOn) R.string.audio_disable else R.string.audio_enable)
        }
    }

    private fun stopWith(
        @StringRes message: Int,
    ) {
        closeControls()
        release()
        ui.status.setText(message)
        ui.showRetry(started)
        if (isInPictureInPictureMode) finish()
    }

    private fun release() {
        route.close()
        runCatching { setAudio(false) }
        secondary.close()
        primary.close()
        lease?.close()
        lease = null
        lens.reset()
        refresh()
    }

    private fun updateSystemBars() {
        val controller = window.insetsController ?: return
        if (PreviewLayoutPolicy.immersive(focusMode, isInPictureInPictureMode, resumed)) {
            controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsets.Type.systemBars())
        } else {
            controller.show(WindowInsets.Type.systemBars())
        }
        ui.layout.requestApplyInsets()
    }

    private fun applyFocus(focused: Boolean) {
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
                primary.rendered,
                pipRequested || isInPictureInPictureMode,
            )
        ) {
            return
        }
        closeControls()
        setAudio(false)
        val params = PictureInPictureParams.Builder().setAspectRatio(primary.pipRatio())
        val bounds = Rect()
        if (ui.first.surface.getGlobalVisibleRect(bounds)) params.setSourceRectHint(bounds)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) params.setAutoEnterEnabled(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) params.setTitle(getString(R.string.camera_title))
        pipRequested = true
        if (!runCatching { enterPictureInPictureMode(params.build()) }.getOrDefault(false)) {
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
            ui.arrange(newConfig, mode, dual)
            updateSystemBars()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) (dialog as? CameraPtzDialog)?.focusLost()
        if (hasFocus && ::ui.isInitialized) updateSystemBars()
    }

    private fun navigateBack() {
        when {
            dialog is CameraPtzDialog -> closeControls()
            focusMode && !isInPictureInPictureMode -> applyFocus(false)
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
            if (CameraObservationService.activeCameraId != null) {
                ui.status.setText(R.string.feed_conflict)
                ui.showRetry(true)
            } else {
                openArchive(day, initialChannel)
            }
        }
    }

    private fun clearOverlays() {
        ui.first.clearAnalysisOverlay()
        ui.second?.clearAnalysisOverlay()
    }

    override fun onPause() {
        resumed = false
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
        resumeNetwork = route.network.takeIf { primary.rendered && (!dual || secondary.rendered) }
        started = false
        if (::ui.isInitialized) {
            talk.clearPending()
            release()
            if (resumeNetwork == null && !ui.retry.isEnabled) ui.status.setText(R.string.camera_preview_paused)
        }
        super.onStop()
    }
}
