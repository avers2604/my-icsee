package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import myicsee.app.R

/** Never persist a channel number. Re-read the current camera map on every new connection. */
internal class XmPtzControls(
    private val host: Activity,
    private val cameraId: String,
    private val panel: LinearLayout,
    private val changed: (XmPtzSession) -> Unit,
) {
    private val row = LinearLayout(host)
    private val calibration = PtzCalibration(host, cameraId)
    private val motor = Button(host)
    private val speed = Button(host)
    private var chooser: AlertDialog? = null

    init {
        for (button in listOf(motor, speed)) {
            row.addView(button, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            PlayerControls.tile(button, 0, 0)
        }
    }

    private fun motorLabel(value: XmPtzMotor): String {
        if (value.source == XmPtzMotor.Source.LEGACY && value.axes == XmPtzMotor.Axes.UNKNOWN) {
            return host.getString(R.string.xm_motor_legacy)
        }
        val axes =
            when (value.axes) {
                XmPtzMotor.Axes.VERTICAL_ONLY -> R.string.xm_motor_vertical
                XmPtzMotor.Axes.HORIZONTAL_ONLY -> R.string.xm_motor_horizontal
                XmPtzMotor.Axes.BOTH_AXES -> R.string.xm_motor_both
                XmPtzMotor.Axes.UNKNOWN -> R.string.xm_motor_confirmed
            }
        return host.getString(R.string.xm_motor_number, value.channel, host.getString(axes))
    }

    private fun speedLabel(value: XmPtzSpeed) =
        host.getString(
            when (value) {
                XmPtzSpeed.LOW -> R.string.xm_motor_slow
                XmPtzSpeed.NORMAL -> R.string.xm_motor_normal
                XmPtzSpeed.HIGH -> R.string.xm_motor_high
            },
        )

    private fun speedFor(motor: XmPtzMotor) = calibration.speed(motor, load(host, cameraId))

    fun restore(session: XmPtzSession) {
        val single = session.selection?.motor ?: return
        session.select(single, speedFor(single))
    }

    fun display(
        session: XmPtzSession,
        enabled: Boolean,
    ) {
        val motors = session.motors
        val current = session.selection
        if (row.parent == null) panel.addView(row, 1, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        motor.text = current?.let { motorLabel(it.motor) } ?: host.getString(R.string.xm_motor_choose)
        motor.isEnabled = enabled && motors.size > 1
        motor.isSelected = current == null
        motor.setOnClickListener {
            choose(R.string.xm_motor_choose, motors.map(::motorLabel), motors.indexOf(current?.motor)) { index ->
                if (session.select(motors[index], speedFor(motors[index]))) changed(session)
            }
        }
        val setting = current?.speed ?: load(host, cameraId)
        speed.text = host.getString(R.string.xm_motor_speed, speedLabel(setting))
        speed.isEnabled = enabled && current != null
        speed.setOnClickListener {
            if (current == null) return@setOnClickListener
            val options = XmPtzSpeed.entries
            choose(R.string.xm_motor_speeds, options.map(::speedLabel), options.indexOf(setting)) { index ->
                val choice = options[index]
                if (session.select(current.motor, choice)) {
                    calibration.saveSpeed(current.motor, choice)
                    changed(session)
                }
            }
        }
    }

    private fun choose(
        title: Int,
        labels: List<String>,
        selected: Int,
        action: (Int) -> Unit,
    ) {
        if (chooser != null || host.isFinishing) return
        chooser =
            AlertDialog
                .Builder(host)
                .setTitle(title)
                .setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, index ->
                    dialog.dismiss()
                    action(index)
                }.setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener { chooser = null }
                .show()
    }

    fun hide() {
        chooser?.dismiss()
        panel.removeView(row)
    }

    companion object {
        private const val PREFS = "xm_ptz_speed"

        fun forget(
            context: Context,
            id: String,
        ) {
            OnvifPtzChoices.forget(context, id)
            PtzCalibration.forget(context, id)
            context
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(id)
                .apply()
        }

        fun load(
            host: Context,
            id: String,
        ): XmPtzSpeed {
            val name = host.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(id, null)
            return XmPtzSpeed.entries.firstOrNull { it.name == name } ?: XmPtzSpeed.NORMAL
        }
    }
}
