package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.InputFilter
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import myicsee.app.R

private const val PTZ_SETTINGS = "onvif_hold_speed"

/** Keep ONVIF velocity separate from the XM motor's integer speed steps. */
internal class OnvifPtzChoices(
    private val host: Activity,
    private val cameraId: String,
    private val client: OnvifMediaClient,
    private val motorKey: String = "",
) {
    private val prefs = host.getSharedPreferences(PTZ_SETTINGS, Context.MODE_PRIVATE)

    private val calibration = PtzCalibration(host, cameraId)

    private fun title(value: PanSpeed) =
        host.getString(
            when (value) {
                PanSpeed.LOW -> R.string.xm_motor_slow
                PanSpeed.NORMAL -> R.string.xm_motor_normal
                PanSpeed.HIGH -> R.string.xm_motor_high
            },
        )

    private fun update(button: Button) {
        button.text = host.getString(R.string.onvif_hold_speed, title(client.speed))
    }

    fun restore(button: Button) {
        val name = calibration.read("$motorKey:speed") ?: prefs.getString(cameraId, null)
        client.speeds.singleOrNull { it.name == name }?.let(client::setSpeed)
        update(button)
    }

    fun pick(button: Button): AlertDialog {
        val choices = client.speeds
        val names = choices.map(::title).toTypedArray()
        return AlertDialog
            .Builder(host)
            .setTitle(R.string.xm_motor_speeds)
            .setSingleChoiceItems(names, choices.indexOf(client.speed)) { dialog, index ->
                dialog.dismiss()
                val choice = choices[index]
                if (client.setSpeed(choice)) {
                    calibration.remember("$motorKey:speed", choice.name)
                    update(button)
                }
            }.setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    fun newPreset(save: (String) -> Unit): AlertDialog {
        val name =
            EditText(host).apply {
                isSaveEnabled = false
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                setSingleLine()
                setHint(R.string.ptz_preset_name)
                filters = arrayOf(InputFilter.LengthFilter(PtzBookmarks.NAME_LIMIT))
            }
        val confirm =
            AlertDialog
                .Builder(host)
                .setTitle(R.string.ptz_preset_new)
                .setMessage(R.string.ptz_preset_confirm)
                .setView(name)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.ptz_preset_create, null)
                .show()
        confirm.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value = name.text.toString().trim()
            if (PtzBookmarks.canCreate(client.presets(), value)) {
                confirm.dismiss()
                save(value)
            } else {
                name.error = host.getString(R.string.ptz_preset_invalid)
            }
        }
        return confirm
    }

    companion object {
        fun forget(
            context: Context,
            id: String,
        ) {
            context
                .getSharedPreferences(PTZ_SETTINGS, Context.MODE_PRIVATE)
                .edit()
                .remove(id)
                .apply()
        }
    }
}
