package myicsee.app.camera

import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import myicsee.app.R

private const val INDICATOR_REFRESH = 1500L
private const val INDICATOR_SIZE = 13f
private const val ZOOM_LIMIT = 4f
private const val BAND_INSET = 6

/** Capture, zoom and analysis belong to the displayed lens only. */
internal class ViewerTools(
    private val host: CameraPreviewActivity,
    private val prefs: ViewerPrefs,
    private val active: () -> LiveCameraStream,
    private val target: () -> CameraVideoFrame,
    private val route: PreviewRoute,
) {
    private val capture = LiveCapture(host, { active().videoClock.get() }) { host.refresh() }
    val recording get() = capture.recording
    fun stopRecording() = capture.close()
    private val widget = CameraWidget.Stream(host, active, target)
    private val replayControl = ReplayControl(host)
    private val timer = object : Runnable {
        override fun run() {
            if (!recording) return
            val elapsed = capture.elapsedSeconds
            actions.stop.text = host.getString(R.string.clip_timer, elapsed / 60, elapsed % 60)
            actions.stop.contentDescription = host.getString(R.string.capture_stop) + " " + actions.stop.text
            actions.stop.postDelayed(this, 500L)
        }
    }

    private val vision by lazy {
        PhoneVision(host) {
            analysing = false
            if (host.interactive) host.refresh()
        }
    }
    private lateinit var actions: ViewerActions
    private var frame: CameraVideoFrame? = null
    private var analysing = false
    val analysisActive get() = analysing
    private val tick =
        object : Runnable {
            override fun run() {
                if (!active().ready || frame == null) return
                actions.info.text = active().indicator(host)
                actions.info.postDelayed(this, INDICATOR_REFRESH)
            }
        }

    fun bind(ui: LivePreviewUi) {
        actions = ui.actions
        actions.stop.setOnClickListener { stopRecording() }
        actions.replay.setOnClickListener {
            if (host.interactive && active().ready && !target().region.cropped) {
                host.present { replayControl.dialog(active(), actions.replay) }
            }
        }
        actions.widget.setOnClickListener {
            host.present { widget.show() }
        }
        actions.capabilities.setOnClickListener {
            host.present { CapabilitySheet(host, ui, active(), target()).also { it.show() } }
        }
        actions.photo.setOnClickListener {
            if (host.interactive && active().ready) capture.photo(target())
        }
        actions.record.setOnClickListener {
            if (host.interactive && (active().ready || capture.recording)) capture.toggle(target())
        }
        actions.options.setOnClickListener { host.present { prefs.dialog() } }
        actions.detect.setOnClickListener {
            if (host.interactive && active().ready) {
                host.dismissControls()
                clearGestures()
                val owner = host.camera
                val camera = if (owner.hasSecondLens()) owner else active().quality ?: owner
                analysing = true
                vision.show(camera, active().index, target(), active().videoClock, route.network, active().replay)
                host.refresh()
            }
        }
        actions.zoom.setOnClickListener {
            if (active().ready) {
                host.dismissControls()
                if (analysing) clearGestures()
                val view = target()
                view.zoom.enabled = true
                val next = if (view.zoom.factor >= ZOOM_LIMIT) 1f else view.zoom.factor * 2f
                view.zoom.zoom(next, view.width / 2f, view.height / 2f)
                refresh(false)
            }
        }
    }

    fun bindFeatures(
        ui: LivePreviewUi,
        device: () -> Boolean,
        failedStream: () -> LiveCameraStream?,
        openArchive: (java.time.LocalDate?, Int?, Int?) -> Unit,
    ) {
        ui.light.setOnClickListener {
            if (device() && !host.cameraCommand(CameraCommand.LIGHT)) {
                host.present { DvripLightingDialog(host, host.camera).also { it.show() } }
            }
        }
        ui.ai.setOnClickListener {
            if (device()) host.present(mute = true) { TrackingSheet(host, host.camera, true).also { it.show() } }
        }
        ui.archive.setOnClickListener { openArchive(null, null, null) }
        ui.events.setOnClickListener {
            host.present(mute = true) {
                CameraEventsDialog(host, host.camera) { day, channel, second ->
                    openArchive(day, channel, second)
                }.also { it.show() }
            }
        }
        ui.zones.setOnClickListener {
            clearGestures()
            host.present(mute = true) { CameraZoneDialog(host, host.camera, active().index).also { it.show() } }
        }
        ui.settings.setOnClickListener {
            val selectedStream = failedStream() ?: active()
            host.present {
                CameraDiagnosticsDialog(
                    host,
                    host.camera,
                    selectedStream.diagnostics(),
                    selectedStream.lastFailure,
                ).also { it.show() }
            }
        }
    }

    fun refresh(motor: Boolean) {
        val live = active().ready
        actions.stop.removeCallbacks(timer)
        actions.stop.visible(recording)
        if (recording) timer.run()
        actions.replay.isEnabled = live && !target().region.cropped && active().replay != null
        replayControl.label(actions.replay, active().replay)
        actions.photo.isEnabled = live
        actions.record.isEnabled = live || capture.recording
        actions.showRecording(capture.recording)
        actions.zoom.isEnabled = live
        actions.detect.isEnabled = live
        actions.info.visible(live)
        actions.info.removeCallbacks(tick)
        if (live) {
            val current = target()
            if (frame !== current) {
                frame?.zoom?.enabled = false
                frame = current
            }
            current.zoom.enabled = !motor && !analysing
            tick.run()
        }
    }

    fun halt() {
        widget.stop()
        capture.close()
        active().replay?.enable(0, false)
        clearGestures()
    }

    fun clearGestures() {
        frame?.zoom?.let {
            it.enabled = false
            it.reset()
        }
        frame = null
        if (::actions.isInitialized) actions.info.removeCallbacks(tick)
        if (analysing) vision.close()
        analysing = false
    }
}

internal class ViewerActions(
    private val host: android.app.Activity,
) {
    val stop = Button(host)
    val replay = Button(host)
    val capabilities = Button(host)
    val widget = Button(host)
    val info = TextView(host)
    val photo = Button(host)
    val record = Button(host)
    val zoom = Button(host)
    val detect = Button(host)
    val options = Button(host)

    fun prepareCapture() {
        LiveLayout.quick(photo, R.drawable.ic_still, R.string.capture_photo, false)
        LiveLayout.quick(record, R.drawable.ic_record17, R.string.capture_video, false)
        PlayerControls.recording(record, false)
        showRecording(false)
    }

    fun showRecording(on: Boolean) {
        if (record.isSelected != on) {
            record.isSelected = on
            val icon = if (on) R.drawable.ic_player21_stop else R.drawable.ic_record17
            record.setCompoundDrawablesRelativeWithIntrinsicBounds(0, icon, 0, 0)
        }
        record.setText(if (on) R.string.player21_record_stop else R.string.capture_video)
        val label = host.getString(if (on) R.string.capture_stop else R.string.player21_record_hint)
        record.contentDescription = label
        record.tooltipText = label
    }

    fun attachStats(parent: LinearLayout) {
        val pad = LiveLayout.dp(host, BAND_INSET)
        info.setPadding(pad, pad, pad, pad)
        info.textSize = INDICATOR_SIZE
        info.setTextColor(0xff84e3d1.toInt())
        info.visible(false)
        parent.addView(info)
    }
}

internal fun LivePreviewUi.audioState(on: Boolean) {
    audio.isSelected = on
    audio.setText(if (on) R.string.player21_listening else R.string.quick_listen)
    audio.setCompoundDrawablesRelativeWithIntrinsicBounds(
        0, if (on) R.drawable.ic_audio else R.drawable.ic_player21_muted, 0, 0,
    )
    audio.contentDescription = audio.context.getString(if (on) R.string.audio_disable else R.string.audio_enable)
    audio.stateDescription = audio.context.getString(if (on) R.string.player21_sound_on else R.string.player21_sound_off)
}
