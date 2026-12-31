package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.lib.EPTZCMD
import com.lib.sdk.bean.PtzCtrlInfoBean
import com.manager.device.DeviceManager
import com.manager.device.config.preset.IPresetManager
import myicsee.app.R
import myicsee.app.camera.OnvifMediaCodec.Direction

/** One channel and one movement. Stops repeat the exact command and speed that started it. */
internal class SdkMotion(private val device: String, private val channel: Int) {
    private var running: Pair<Int, Int>? = null
    private var serial = 0

    fun start(command: Int, speed: Int): PtzCtrlInfoBean? {
        if (running != null || speed !in 1..8 || channel !in 0 until CloudLink.CHANNELS ||
            command !in EPTZCMD.TILT_UP..EPTZCMD.IRIS_CLOSE
        ) return null
        running = command to speed
        return packet(command, speed, false)
    }

    fun stop(): PtzCtrlInfoBean? {
        val (command, speed) = running ?: return null
        running = null
        return packet(command, speed, true)
    }

    val moving get() = running != null

    fun current(seq: Int) = serial == seq

    private fun packet(command: Int, rate: Int, stop: Boolean) = PtzCtrlInfoBean().apply {
        devId = device
        chnId = channel
        ptzCommandId = command
        speed = rate
        isStop = stop
        seq = ++serial
    }
}

internal class SdkPtz(
    private val host: Activity,
    private val box: LinearLayout,
    cameraId: String,
    private val device: String,
    private val channel: Int,
    private val live: () -> Boolean,
) : AutoCloseable, PtzTouch.VariableMotor {
    private val main = Handler(Looper.getMainLooper())
    private val motion = SdkMotion(device, channel)
    private val touch = PtzTouch(this)
    private val key = "sdk:$channel"
    private val calibration = PtzCalibration(host, cameraId)
    private val status = TextView(host)
    private var speed = calibration.read("rate:$key")?.toIntOrNull()?.takeIf { it in 1..8 } ?: 2
    override val speedLimit: Int get() = speed
    private var point = 1
    private var dialog: AlertDialog? = null
    private var pendingStop: PtzCtrlInfoBean? = null
    private var presets: IPresetManager? = null
    private var generation = 0
    private var closed = false
    val stopping get() = motion.moving || pendingStop != null
    private val surface = SdkPtzSurface(host) {
        !closed && box.isShown && live() && !stopping
    }
    private val opticalStop = Runnable { release() }
    private val stopDeadline = Runnable {
        if (pendingStop != null) {
            touch.stopped(false)
            status.setText(R.string.sdk24_ptz_fail)
        }
    }

    fun video(frame: FrameLayout?) {
        if (closed) return
        touch.attachVideo(null)
        (surface.parent as? FrameLayout)?.removeView(surface)
        if (frame == null) return
        frame.addView(surface, MATCH_PARENT, MATCH_PARENT)
        touch.attachVideo(surface)
    }

    private fun gestureArea() {
        val options = host.resources.getStringArray(R.array.ptz26_region_choices)
        val hint = TextView(host).apply { setText(host.getString(R.string.ptz26_hint, channel + 1)) }
        val select = button(R.string.ptz26_area) { action ->
            halt()
            val inset = LiveLayout.dp(host, 20)
            val title = TextView(host).apply {
                setPadding(inset, inset, inset, inset / 2)
                text = host.getString(R.string.ptz26_regions, channel + 1) + "\n\n" +
                    host.getString(R.string.ptz26_region_help)
            }
            dialog = AlertDialog.Builder(host)
                .setCustomTitle(title)
                .setSingleChoiceItems(options, surface.region.ordinal) { d, index ->
                    d.dismiss()
                    if (!closed && box.isShown) {
                        surface.region = PtzRegion.entries[index]
                        hint.visible(surface.region != PtzRegion.OFF)
                        action.text = host.getString(R.string.ptz26_area, options[index])
                    }
                }
                .setNegativeButton(android.R.string.cancel, null).show()
        }
        select.text = host.getString(R.string.ptz26_area, options[surface.region.ordinal])
        box.addView(select, MATCH_PARENT, WRAP_CONTENT)
        box.addView(hint, MATCH_PARENT, WRAP_CONTENT)
    }

    fun show() {
        status.accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        status.text = host.getString(R.string.sdk24_ptz_help, channel + 1)
        box.addView(status)
        touch.install(box, mutableListOf())
        gestureArea()
        box.addView(PtzShortRow(host).apply {
            bind(calibration, key, touch) { dialog = it }
        }, MATCH_PARENT, WRAP_CONTENT)
        pair(button(R.string.sdk24_ptz_speed) { action ->
            halt()
            val options = (1..8).map { level -> host.getString(R.string.sdk24_ptz_speed, level) }.toTypedArray()
            dialog = AlertDialog.Builder(host).setSingleChoiceItems(options, speed - 1) { d, index ->
                d.dismiss()
                if (!closed && box.isShown) {
                    speed = index + 1
                    calibration.remember("rate:$key", speed.toString())
                    action.text = options[index]
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
        }.apply { text = host.getString(R.string.sdk24_ptz_speed, speed) },
            button(R.string.ptz20_axes) { halt(); dialog = calibration.edit(host, key) })
        pair(optical(R.string.sdk24_zoom_out, EPTZCMD.ZOOM_OUT), optical(R.string.sdk24_zoom_in, EPTZCMD.ZOOM_IN))
        pair(optical(R.string.sdk24_focus_near, EPTZCMD.FOCUS_NEAR), optical(R.string.sdk24_focus_far, EPTZCMD.FOCUS_FAR))
        pair(optical(R.string.sdk24_iris_close, EPTZCMD.IRIS_CLOSE), optical(R.string.sdk24_iris_open, EPTZCMD.IRIS_OPEN))
        pair(button(R.string.sdk24_preset) { selector ->
            halt()
            val choices = (1..16).map { host.getString(R.string.sdk24_preset, it) }.toTypedArray()
            dialog = AlertDialog.Builder(host).setSingleChoiceItems(choices, point - 1) { d, index ->
                d.dismiss()
                point = index + 1
                selector.text = choices[index]
            }.setNegativeButton(android.R.string.cancel, null).show()
        }.apply { text = host.getString(R.string.sdk24_preset, point) },
            button(R.string.sdk24_goto) { request(point, point, false) })
        pair(button(R.string.sdk24_save) {
            confirm(R.string.sdk24_save_ask) { request(point, point, true) }
        }, button(R.string.sdk24_patrol) {
            if (point == 1) status.setText(R.string.sdk24_select_end)
            else confirm(R.string.sdk24_patrol_ask) { request(1, point, false) }
        })
    }

    private fun confirm(prompt: Int, action: () -> Unit) {
        halt()
        dialog = AlertDialog.Builder(host).setMessage(host.getString(prompt, point))
            .setPositiveButton(android.R.string.ok) { _, _ -> action() }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun pair(a: Button, b: Button) {
        val row = LinearLayout(host)
        for (button in listOf(a, b)) row.addView(button, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        box.addView(row, MATCH_PARENT, WRAP_CONTENT)
    }

    private fun button(label: Int, clicked: (Button) -> Unit) = Button(host).apply {
        isAllCaps = false
        setText(label)
        setOnClickListener { if (!closed && box.isShown) clicked(this) }
    }

    private fun optical(label: Int, code: Int) = button(label) {
        if (begin(code)) main.postDelayed(opticalStop, touch.duration.ms.toLong())
    }

    override fun start(direction: Direction) = start(direction, speed)

    override fun start(direction: Direction, rate: Int) = begin(
        when (calibration.axes(key).apply(direction)) {
            Direction.UP -> EPTZCMD.TILT_UP
            Direction.DOWN -> EPTZCMD.TILT_DOWN
            Direction.RIGHT -> EPTZCMD.PAN_RIGHT
            Direction.LEFT -> EPTZCMD.PAN_LEFT
        },
        rate.coerceIn(1, speed),
    )

    private fun canMove(): Boolean {
        if (closed || !box.isShown || !live() || pendingStop != null) {
            status.setText(if (pendingStop != null) R.string.sdk24_ptz_fail else R.string.sdk24_ptz_block)
            return false
        }
        return true
    }

    private fun begin(command: Int, rate: Int = speed): Boolean {
        if (!canMove()) return false
        cancelPresets()
        val message = motion.start(command, rate) ?: return false
        status.setText(R.string.sdk24_ptz_move)
        send(message)
        return true
    }

    private fun callback(action: (Boolean) -> Unit) = object : DeviceManager.OnDevManagerListener<Any> {
        override fun onSuccess(dev: String?, id: Int, data: Any?) { main.post { if (!closed) action(true) } }
        override fun onFailed(dev: String?, id: Int, message: String?, code: Int) {
            main.post { if (!closed) action(false) }
        }
    }

    private fun send(message: PtzCtrlInfoBean) {
        fun complete(ok: Boolean) {
            if (closed || !motion.current(message.seq)) return
            if (message.isStop) {
                if (pendingStop !== message) return
                main.removeCallbacks(stopDeadline)
                if (ok) pendingStop = null
                status.setText(if (ok) R.string.ptz_stopped else R.string.sdk24_ptz_fail)
                touch.stopped(ok && live())
            } else if (!ok) {
                halt()
                status.setText(R.string.sdk24_ptz_fail)
            }
        }
        val accepted = runCatching {
            DeviceManager.getInstance().devPTZControl(message, callback(::complete))
        }.getOrDefault(false)
        if (!accepted) main.post { complete(false) }
    }

    override fun release() {
        main.removeCallbacks(opticalStop)
        val message = motion.stop() ?: return
        pendingStop = message
        status.setText(R.string.sdk24_ptz_stop)
        main.postDelayed(stopDeadline, 2500)
        send(message)
    }

    override fun stop() = halt()

    fun halt() {
        val previous = pendingStop
        touch.clear()
        cancelPresets()
        release()
        // The red stop button can repeat an unconfirmed stop, never a movement.
        if (previous != null) send(previous)
    }

    private fun cancelPresets() {
        generation++
        val old = presets
        presets = null
        runCatching { old?.release() }
    }

    private fun request(index: Int, end: Int, save: Boolean) {
        halt()
        if (!canMove()) return
        val ticket = generation
        var waiting = true
        fun complete(ok: Boolean) {
            if (ticket != generation || !waiting || closed) return
            waiting = false
            if (!ok) {
                cancelPresets()
                status.setText(R.string.sdk24_ptz_fail)
            } else if (index < end && !save) {
                status.setText(R.string.ptz_patrol_running)
                main.postDelayed({
                    if (ticket == generation && canMove()) request(index + 1, end, false)
                }, 10_000)
            } else status.setText(R.string.sdk24_sent)
        }
        status.setText(R.string.sdk24_sent)
        val accepted = runCatching {
            val control = DeviceManager.getInstance().createPresetManager(device, callback(::complete))
            presets = control
            if (save) control.addPreset(channel, index) else control.turnPreset(channel, index)
        }.getOrDefault(false)
        if (!accepted) complete(false) else main.postDelayed({ complete(false) }, 8000)
    }

    override fun close() {
        if (closed) return
        halt()
        video(null)
        closed = true
        main.removeCallbacksAndMessages(null)
        touch.dispose()
        dialog?.dismiss()
    }
}
