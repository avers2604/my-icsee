package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.StringRes
import myicsee.app.R
import myicsee.app.camera.OnvifMediaCodec.Direction
import myicsee.app.camera.OnvifMediaCodec.Preset
import myicsee.app.camera.OnvifMediaCodec.Step
import myicsee.core.RecordingPolicy
import java.io.IOException
import kotlin.concurrent.thread

private const val PICKER_HEIGHT_DP = 48
private const val PATROL_MS = 45000L
private const val DWELL_MS = 5000L
private const val POLL_MS = 100L

private fun LinearLayout.addRow(view: View) = addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

/** Live hold by default. Relative steps, presets and a single patrol load only on request. */
@Suppress("LongParameterList")
internal class CameraPtzDialog(
    private val activity: Activity,
    private val camera: CameraProfile,
    private val controls: ScrollView,
    private val previous: LinearLayout,
    private val back: Runnable,
    device: Boolean,
    private val gestureSurface: View?,
    dualLens: Boolean,
    private val secondLens: Boolean,
    private val overlay: PtzOverlay? = null,
    private val expectedSource: String = "",
    private val lensState: (() -> PtzLensState)? = null,
) : AutoCloseable {
    constructor(
        activity: Activity,
        camera: CameraProfile,
        controls: ScrollView,
        previous: LinearLayout,
        back: Runnable,
        device: Boolean,
    ) : this(activity, camera, controls, previous, back, device, null, camera.hasSecondLens(), !device)

    private val xm = XmPtzPanel(
        activity, camera, back, gestureSurface, dualLens || !device || secondLens, overlay, lensState,
        if (secondLens) 2 else 1,
    )
    private val calibration = PtzCalibration(activity, camera.id)
    private var zones: PtzZoneMap? = null
    private var manualMove: PtzManualMove? = null

    private fun motorKey(current: OnvifMediaClient) =
        PtzCalibration.tag("onvif", current.motorIdentity.ifEmpty { camera.profileToken }, expectedSource)

    private val panel = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val actions = mutableListOf<Button>()
    private var scrollY = 0
    private lateinit var status: TextView
    private var busy = false
    private var stepPicker: Spinner? = null
    private var choiceDialog: AlertDialog? = null
    private var chooseXm: Button? = null
    private var halt: Button? = null
    private var touch: PtzTouch? = null
    private var holding = false

    @Volatile private var xmActive = false

    @Volatile private var patrolCancelled = false

    @Volatile private var client: OnvifMediaClient? = null

    @Volatile private var closed = false

    fun show() {
        if (closed || panel.parent != null) return
        scrollY = controls.scrollY
        controls.removeView(previous)
        controls.addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        controls.scrollTo(0, 0)
        prepare(false)
    }

    private fun resetPanel() {
        zones?.close()
        zones = null
        overlay?.clear()
        touch?.dispose()
        panel.removeAllViews()
        actions.clear()
        halt = null
        stepPicker = null
        touch = null
        val heading = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        panel.addRow(heading)
        val title = if (camera.hasOnvif()) R.string.ptz_onvif_title else R.string.ptz_xm_title
        LiveLayout.panHeading(heading, title, back)
        status = TextView(activity)
        LiveLayout.hint(status)
        status.setText(if (camera.hasOnvif()) R.string.camera_ptz_loading else R.string.ptz_rtsp)
        panel.addRow(status)
        lensState?.let { state ->
            actions.add(option(R.string.ptz20_lenses) {
                val key = PtzCalibration.tag("view", expectedSource.ifEmpty { camera.profileToken })
                choiceDialog = state().dialog(activity, calibration, key, state)
            })
        }
        chooseXm =
            option(R.string.ptz_xm) {
                xm.choose(panel) {
                    xmActive = true
                    zones?.close()
                    zones = null
                    overlay?.clear()
                    touch?.dispose()
                    touch = null
                    client?.close()
                    client = null
                    controls.scrollTo(0, 0)
                }
            }
        controls.scrollTo(0, 0)
    }

    private fun option(
        @StringRes label: Int,
        next: () -> Unit,
    ): Button {
        val button = Button(activity)
        panel.addRow(button)
        PlayerControls.tile(button, 0, label)
        button.setOnClickListener { if (!closed && !busy && !xmActive) next() }
        return button
    }

    // Camera workers may fail in networking, TLS or XML. Only local error labels reach the UI.
    @Suppress("TooGenericExceptionCaught")
    private fun prepare(detailed: Boolean) {
        if (closed || busy || xmActive) return
        client?.close()
        client = null
        resetPanel()
        if (!camera.hasOnvif()) return
        thread(name = "MyICSee-ptz-prepare") {
            try {
                val endpoint = OnvifDiscovery.Result(camera.host(), camera.deviceService)
                val current =
                    OnvifMediaClient(activity, endpoint, camera.user, camera.password, cameraId = camera.id)
                client = current
                if (closed || xmActive) {
                    current.close()
                    return@thread
                }
                if (detailed || expectedSource.isNotEmpty()) {
                    current.preparePtz(camera.profileToken, expectedSource)
                } else {
                    current.prepareLivePtz(camera.profileToken)
                }
                activity.runOnUiThread {
                    if (activeClient === current) render(current, detailed || expectedSource.isNotEmpty())
                }
            } catch (failure: Exception) {
                activity.runOnUiThread {
                    if (!closed && !xmActive) preparationError(failure, detailed)
                }
            }
        }
    }

    private val activeClient: OnvifMediaClient?
        get() = if (closed || xmActive) null else client

    private fun preparationError(
        failure: Exception,
        detailed: Boolean,
    ) {
        val error = errorLabel(failure, R.string.camera_ptz_failed)
        status.setText(error)
        overlay?.warn(error)
        val current = client
        if (current != null && current.canTryManualPtz()) {
            status.setText(R.string.ptz_service_timeout)
            option(R.string.ptz_direct) {
                try {
                    current.prepareManualPtz(camera.profileToken)
                    resetPanel()
                    render(current, false)
                } catch (_: IOException) {
                    status.setText(R.string.ptz_service_error)
                }
            }
        }
        option(R.string.ptz_reload) { prepare(false) }
        if (!detailed && expectedSource.isEmpty() && failure !is CameraAccessDenied) {
            option(R.string.ptz_details) { prepare(true) }
        }
    }

    private fun render(
        current: OnvifMediaClient,
        detailed: Boolean,
    ) {
        chooseXm?.let { panel.removeView(it) }
        val lensButton = actions.firstOrNull()
        lensButton?.let { panel.removeView(it) }
        // Prefer holds when supported and leave relative steps available for other cameras.
        val steps = listOf(Step.PULSE, Step.SMALL, Step.MEDIUM, Step.LARGE).filter(current::supports)
        if (steps.isNotEmpty()) Motor(current, steps).install()
        if (Step.PULSE !in steps) overlay?.warn(R.string.overlay_setup)
        val presets = current.presets()
        if (presets.isNotEmpty() || current.allowNewPreset) PresetActions(current, presets).install(steps.isEmpty())
        val none = steps.isEmpty() && presets.isEmpty() && !current.allowNewPreset
        status.setText(readyLabel(none, current.manualPtz(), Step.PULSE in steps, gestureSurface != null))
        lensButton?.let { panel.addRow(it) }
        chooseXm?.let {
            panel.addRow(it)
            actions.add(it)
        }
        actions.add(option(if (detailed) R.string.ptz_reload else R.string.ptz_details) { prepare(!detailed) })
    }

    private inner class Motor(
        private val current: OnvifMediaClient,
        private val steps: List<Step>,
    ) : PtzTouch.Motor {
        fun install() {
            if (steps.size > 1) {
                val picker = Spinner(activity)
                val labels = steps.map { activity.getString(stepLabel(it)) }
                val items = ArrayAdapter(activity, android.R.layout.simple_spinner_item, labels)
                items.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                picker.adapter = items
                picker.minimumHeight = LiveLayout.dp(activity, PICKER_HEIGHT_DP)
                stepPicker = picker
                panel.addRow(picker)
            }
            if (current.speeds.size > 1) {
                val choices = OnvifPtzChoices(activity, camera.id, current, motorKey(current))
                lateinit var speed: Button
                speed = option(R.string.xm_motor_speeds) { choiceDialog = choices.pick(speed) }
                choices.restore(speed)
                actions.add(speed)
            }
            panel.removeView(status)
            if (lensState?.invoke()?.paired == true) {
                val label = activity.getString(R.string.ptz23_video, if (secondLens) 2 else 1)
                panel.addRow(TextView(activity).apply {
                    LiveLayout.hint(this)
                    text = activity.getString(R.string.ptz23_target, label, activity.getString(R.string.overlay_onvif))
                })
            }
            val pad = PtzTouch(this)
            touch = pad
            val stop = pad.install(panel, actions)
            halt = stop
            if (Step.PULSE in steps) {
                pad.attachVideo(gestureSurface)
                overlay?.bind(pad, stop, activity.getString(R.string.overlay_onvif))
            }
            panel.addRow(status)
            if (Step.PULSE in steps) {
                val limit = PtzShortRow(activity)
                panel.addRow(limit)
                limit.bind(calibration, motorKey(current), pad) { choiceDialog = it }
                actions.add(limit.toggle)
                actions.add(limit.duration)
            }
            actions.add(option(R.string.ptz20_axes) {
                choiceDialog = calibration.edit(activity, motorKey(current))
            })
        }

        private fun selected() = steps.getOrNull(stepPicker?.selectedItemPosition ?: 0) ?: steps.first()

        override fun continuous() = selected() == Step.PULSE

        override fun step(direction: Direction) {
            if (activeClient !== current || busy) return
            val step = selected()
            val adjusted = calibration.axes(motorKey(current)).apply(direction)
            dispatch(manual = true) { current.move(adjusted, step) }
        }

        override fun start(direction: Direction): Boolean {
            if (activeClient !== current || busy) return false
            current.armHold()
            holding = true
            dispatch(hold = calibration.axes(motorKey(current)).apply(direction))
            return true
        }

        override fun release() {
            current.endHold()
            if (holding && !closed) status.motion(overlay, R.string.ptz_stopping)
        }

        override fun stop() {
            if (activeClient !== current) return
            if (holding) {
                release()
            } else if (manualMove != null) {
                cancelManual()
            } else if (!busy) {
                dispatch { current.stop() }
            }
        }
    }

    private inner class PresetActions(
        private val current: OnvifMediaClient,
        private val presets: List<Preset>,
    ) {
        private val names = presets.map { it.name }.toTypedArray()
        private lateinit var patrolStop: Button
        private var patrolling = false

        private fun savePreset(name: String) {
            if (activeClient !== current || busy) return
            setBusy(true)
            status.setText(R.string.ptz_preset_saving)
            thread(name = "MyICSee-ptz-save") {
                val result =
                    try {
                        current.createPreset(name)
                        R.string.ptz_preset_saved
                    } catch (_: CameraAccessDenied) {
                        R.string.ptz_denied
                    } catch (_: OnvifFailure.Unsupported) {
                        R.string.ptz_command_unsupported
                    } catch (_: IOException) {
                        R.string.ptz_preset_uncertain
                    }
                activity.runOnUiThread {
                    if (activeClient !== current) return@runOnUiThread
                    setBusy(false)
                    resetPanel()
                    render(current, true)
                    status.setText(result)
                }
            }
        }

        fun install(noMoves: Boolean) {
            if (current.allowNewPreset) {
                actions.add(
                    option(R.string.ptz_preset_new) {
                        choiceDialog = OnvifPtzChoices(activity, camera.id, current).newPreset(::savePreset)
                    },
                )
            }
            if (presets.isNotEmpty()) {
                actions.add(option(R.string.camera_ptz_presets) { selectOne() })
                actions.add(option(R.string.ptz20_zones) {
                    zones?.close()
                    zones = PtzZoneMap(
                        activity, camera.id, lensState?.invoke()?.paired == true, motorKey(current), presets,
                    ) { preset ->
                        if (activeClient === current) dispatch(manual = true) { current.gotoPreset(preset) }
                    }.also { it.show() }
                })
            }
            if (presets.size >= 2) {
                actions.add(option(R.string.ptz_patrol) { choosePatrol() })
                patrolStop = Button(activity)
                panel.addRow(patrolStop)
                PlayerControls.tile(patrolStop, 0, R.string.ptz_patrol_stop)
                patrolStop.visibility = View.GONE
                patrolStop.setOnClickListener {
                    if (patrolling) {
                        patrolCancelled = true
                        patrolStop.isEnabled = false
                        status.setText(R.string.ptz_patrol_stopping)
                    }
                }
            }
            if (noMoves &&
                presets.isNotEmpty()
            ) {
                val button = Button(activity)
                panel.addRow(button)
                PlayerControls.tile(button, 0, R.string.camera_ptz_stop)
                halt = button
                actions.add(button)
                button.setOnClickListener {
                    if (manualMove != null) cancelManual() else if (activeClient === current) dispatch { current.stop() }
                }
            }
        }

        private fun selectOne() {
            choiceDialog =
                AlertDialog
                    .Builder(activity)
                    .setTitle(R.string.camera_ptz_presets)
                    .setItems(names) { _, i ->
                        if (activeClient === current) dispatch(manual = true) { current.gotoPreset(presets[i]) }
                    }.setNegativeButton(android.R.string.cancel, null)
                    .show()
        }

        private fun choosePatrol() {
            val chosen = BooleanArray(names.size)
            val dialog =
                AlertDialog
                    .Builder(activity)
                    .setTitle(R.string.ptz_patrol_select)
                    .setMultiChoiceItems(names, chosen) { _, i, on -> chosen[i] = on }
                    .setPositiveButton(android.R.string.ok, null)
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            choiceDialog = dialog
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (activeClient !== current || busy) return@setOnClickListener
                val indices = chosen.indices.filter { chosen[it] }.toIntArray()
                if (!RecordingPolicy.validPatrol(indices, presets.size)) {
                    Toast.makeText(activity, R.string.ptz_patrol_select, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                dialog.dismiss()
                choiceDialog =
                    AlertDialog
                        .Builder(activity)
                        .setMessage(R.string.ptz_patrol_confirm)
                        .setPositiveButton(android.R.string.ok) { _, _ -> startPatrol(indices) }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
            }
        }

        private fun startPatrol(indices: IntArray) {
            if (activeClient !== current || busy || !RecordingPolicy.validPatrol(indices, presets.size)) return
            patrolling = true
            patrolCancelled = false
            setBusy(true)
            patrolStop.visibility = View.VISIBLE
            patrolStop.isEnabled = true
            status.setText(R.string.ptz_patrol_running)
            thread(name = "MyICSee-ptz-patrol") {
                val result =
                    try {
                        visitPresets(indices)
                    } catch (_: Exception) {
                        R.string.camera_ptz_uncertain
                    }
                activity.runOnUiThread {
                    if (activeClient !== current) return@runOnUiThread
                    patrolling = false
                    setBusy(false)
                    patrolStop.visibility = View.GONE
                    status.setText(result)
                }
            }
        }

        private fun visitPresets(indices: IntArray): Int {
            val deadline = SystemClock.elapsedRealtime() + PATROL_MS
            var inMotion = false
            try {
                for (index in indices) {
                    if (closed || patrolCancelled) break
                    checkDeadline(deadline)
                    inMotion = true
                    current.gotoPreset(presets[index])
                    val dwell = SystemClock.elapsedRealtime() + DWELL_MS
                    while (!closed && !patrolCancelled && SystemClock.elapsedRealtime() < dwell) {
                        checkDeadline(deadline)
                        Thread.sleep(POLL_MS)
                    }
                }
                if (!closed && !patrolCancelled) inMotion = false
            } catch (denied: CameraAccessDenied) {
                inMotion = false
                throw denied
            } finally {
                // Closing the dialog cancels the normal transport. Stop still uses the original network.
                if (inMotion) current.stopPatrol()
            }
            return if (closed || patrolCancelled) R.string.ptz_patrol_stopped else R.string.ptz_patrol_done
        }

        private fun checkDeadline(deadline: Long) {
            if (SystemClock.elapsedRealtime() >= deadline) throw IOException("Patrol deadline")
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        stepPicker?.isEnabled = !value
        // The initiating view must still receive UP and CANCEL.
        for (button in actions) {
            val holdControl = button === halt || button.tag is Direction
            button.isEnabled = !value || (holding && holdControl) || (manualMove != null && button === halt)
        }
    }

    // Only the confirmed end of a live hold may continue a direction change.
    @Suppress("TooGenericExceptionCaught")
    private fun dispatch(
        hold: Direction? = null,
        manual: Boolean = false,
        command: () -> Unit = {},
    ) {
        val current = activeClient ?: return
        if (busy) return
        val guard = if (manual) PtzManualMove(stop = current::stopPatrol) else null
        manualMove = guard
        current.manualMove = guard
        setBusy(true)
        val live = hold != null
        status.motion(overlay, if (live) R.string.ptz_drag_active else R.string.camera_ptz_sending)
        thread(name = "MyICSee-ptz-command") {
            if (closed) return@thread
            var acknowledged = false
            val result =
                try {
                    if (hold == null) command() else acknowledged = current.hold(hold)
                    if (live) R.string.ptz_hold_finished else R.string.camera_ptz_sent
                } catch (failure: Exception) {
                    errorLabel(failure, R.string.camera_ptz_uncertain)
                }
            val label = try {
                if (guard?.finish() == true) R.string.ptz_stopped else result
            } catch (_: Exception) {
                R.string.camera_ptz_uncertain
            }
            current.manualMove = null
            activity.runOnUiThread {
                if (activeClient !== current) return@runOnUiThread
                manualMove = null
                holding = false
                setBusy(false)
                status.motion(overlay, label)
                if (label != R.string.ptz_hold_finished && label != R.string.camera_ptz_sent &&
                    label != R.string.ptz_stopped
                ) overlay?.warn(label)
                touch?.stopped(acknowledged)
            }
        }
    }

    private fun cancelManual() {
        val move = manualMove ?: return
        move.cancel()
        if (!closed) status.motion(overlay, R.string.ptz_stopping)
    }

    fun focusLost() {
        cancelManual()
        touch?.release()
        xm.focusLost()
        patrolCancelled = true
    }

    override fun close() {
        closed = true
        focusLost()
        zones?.close()
        zones = null
        overlay?.clear()
        touch?.dispose()
        xm.close()
        client?.close()
        client = null
        choiceDialog?.dismiss()
        choiceDialog = null
        if (panel.parent === controls) {
            controls.removeView(panel)
            controls.addView(previous, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            controls.post { if (previous.parent === controls) controls.scrollTo(0, scrollY) }
        }
    }
}

@StringRes
private fun errorLabel(
    cause: Exception,
    @StringRes fallback: Int,
) = when (cause) {
    is CameraAccessDenied -> R.string.ptz_denied
    is DiscoveryFailure -> cause.messageRes
    is OnvifFailure -> cause.messageRes
    is OnvifFailure.Unsupported -> R.string.ptz_command_unsupported
    else -> fallback
}

@StringRes
private fun stepLabel(step: Step) =
    when (step) {
        Step.SMALL -> R.string.camera_ptz_small
        Step.MEDIUM -> R.string.camera_ptz_medium
        Step.LARGE -> R.string.camera_ptz_large
        Step.PULSE -> R.string.ptz_pulse
    }

@StringRes
private fun readyLabel(
    unsupported: Boolean,
    manual: Boolean,
    live: Boolean,
    swipe: Boolean,
) = when {
    unsupported -> R.string.camera_ptz_unsupported
    manual && swipe -> R.string.ptz_swipe_try
    manual -> R.string.ptz_try_hold
    live && swipe -> R.string.ptz_swipe_hint
    live -> R.string.ptz_live_ready
    else -> R.string.camera_ptz_ready
}
