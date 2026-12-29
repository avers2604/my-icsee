package myicsee.app.camera

import android.widget.Button
import myicsee.app.R

/** A local gesture preference scoped to an already resolved motor. Never opens a device session. */
internal fun Button.bindShortHold(
    calibration: PtzCalibration,
    motorKey: String,
    touch: PtzTouch,
) {
    val key = "short:$motorKey"
    PlayerControls.tile(this, 0, 0)
    fun render(on: Boolean) {
        touch.shortHold = on
        isSelected = on
        text = context.getString(
            if (on) R.string.ptz22_short_on else R.string.ptz22_short_off,
            PtzPulse.TAP_MS,
        )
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
