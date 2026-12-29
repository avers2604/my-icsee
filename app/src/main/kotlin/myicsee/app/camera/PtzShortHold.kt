package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.Button
import android.widget.LinearLayout
import myicsee.app.R

internal enum class PtzDuration(val ms: Int) {
    FINE(120),
    STANDARD(PtzPulse.TAP_MS),
    LONGER(400);

    companion object {
        fun read(value: String?) = entries.firstOrNull { it.ms.toString() == value } ?: STANDARD
    }
}

/** A local gesture preference scoped to an already resolved motor. Never opens a device session. */
internal fun Button.bindShortHold(
    calibration: PtzCalibration,
    motorKey: String,
    touch: PtzTouch,
    duration: Button? = null,
) {
    val key = "short:$motorKey"
    touch.duration = PtzDuration.read(calibration.read("duration:$motorKey"))
    PlayerControls.tile(this, 0, 0)
    fun render(on: Boolean) {
        touch.shortHold = on
        isSelected = on
        text = when {
            !on -> context.getString(R.string.ptz22_short_off)
            duration != null -> context.getString(R.string.ptz23_on)
            else -> context.getString(R.string.ptz22_short_on, touch.duration.ms)
        }
        duration?.visible(on)
        tooltipText = context.getString(R.string.ptz22_short_help)
        contentDescription = "$text. $tooltipText"
    }
    render(calibration.read(key) == "1")
    setOnClickListener {
        if (isEnabled) {
            render(!isSelected)
            calibration.remember(key, if (isSelected) "1" else null)
        }
    }
}

/** The second control appears only when the hold limit is enabled. */
internal class PtzShortRow(private val host: Activity) : LinearLayout(host) {
    val toggle = Button(host)
    val duration = Button(host)
    private var boundKey: String? = null

    init {
        addView(toggle, LayoutParams(0, MATCH_PARENT, 2f))
        addView(duration, LayoutParams(0, MATCH_PARENT, 1f))
        PlayerControls.tile(duration, 0, 0)
    }

    fun bind(
        calibration: PtzCalibration,
        motorKey: String,
        touch: PtzTouch,
        opened: (AlertDialog) -> Unit,
    ) {
        boundKey = motorKey
        toggle.bindShortHold(calibration, motorKey, touch, duration)
        fun update() {
            duration.text = host.getString(R.string.ptz23_choose, touch.duration.ms)
            duration.contentDescription = host.getString(R.string.ptz23_option, touch.duration.ms)
        }
        update()
        duration.setOnClickListener {
            if (!duration.isEnabled || !touch.shortHold || host.isFinishing) return@setOnClickListener
            val options = PtzDuration.entries
            val labels = options.map { host.getString(R.string.ptz23_ms, it.ms) }.toTypedArray()
            val picker = AlertDialog.Builder(host)
                .setTitle(R.string.ptz23_duration)
                .setSingleChoiceItems(labels, options.indexOf(touch.duration)) { dialog, index ->
                    dialog.dismiss()
                    if (boundKey == motorKey && duration.isEnabled && touch.shortHold && !host.isFinishing) {
                        touch.duration = options[index]
                        calibration.remember("duration:$motorKey", touch.duration.ms.toString())
                        update()
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            opened(picker)
        }
    }
}
