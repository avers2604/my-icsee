package myicsee.app.camera

import android.app.Activity
import android.text.InputFilter
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import myicsee.app.R

private const val MAX_SETTING_DIGITS = 4
private val nightLabels =
    intArrayOf(R.string.night_auto, R.string.night_day, R.string.night_night, R.string.night_schedule)

private fun DvripSmartField.label(): Int =
    when (this) {
        DvripSmartField.TRACKING -> R.string.smart_field_tracking
        DvripSmartField.RETURN_TIME -> R.string.smart_field_return
        DvripSmartField.HUMAN -> R.string.smart_field_human
        DvripSmartField.BOX -> R.string.smart_field_box
        DvripSmartField.MOTION -> R.string.smart_field_motion
        DvripSmartField.SENSITIVITY -> R.string.smart_field_sensitivity
        DvripSmartField.BEEP -> R.string.smart_field_beep
        DvripSmartField.ALARM_LIGHT -> R.string.smart_field_alarm_light
        DvripSmartField.NIGHT_VISION -> R.string.smart_field_night_vision
        DvripSmartField.NIGHT_ENHANCE -> R.string.smart_field_night_enhance
        DvripSmartField.DAY_NIGHT -> R.string.smart_field_day_night
        else -> error("Field not supported by this dialog")
    }

// Tracking and human detection must remain consistent with the separate tracking sheet.
private fun DvripSmartStatus.editableValue(field: DvripSmartField): Int? {
    val current = value(field)
    val trackingRequiresHuman = field == DvripSmartField.HUMAN && current == 1 && tracking != 0
    return current.takeUnless { field == DvripSmartField.TRACKING || trackingRequiresHuman }
}

/** Explicit foreground DVRIP smart inspection, one optional typed tracking change. */
internal class DvripSmartDialog(
    activity: Activity,
    camera: CameraProfile,
) : DvripControlDialog(activity, camera, R.string.smart_title) {
    fun show() {
        askForLogin(R.string.smart_read) { login ->
            execute("smart-read", login, request = { it.inspectSmart(login.user, login.password) }) {
                showResult(it, Login(login.user, login.password, login.compatible))
            }
        }
    }

    private fun flag(value: Boolean?): String =
        activity.getString(
            when (value) {
                null -> R.string.camera_dvrip_unknown
                true -> R.string.smart_on
                false -> R.string.smart_off
            },
        )

    private fun showResult(
        status: DvripSmartStatus,
        login: Login,
    ) {
        fun number(value: Int?): String = value?.toString() ?: activity.getString(R.string.camera_dvrip_unknown)

        val summary =
            activity.getString(
                R.string.smart_result,
                flag(status.tracking?.let { it == 1 }),
                number(status.returnTime),
                flag(status.human),
                flag(status.box),
                flag(status.motion),
                number(status.sensitivity),
                flag(status.beep),
                flag(status.alarmLight),
            )
        val form = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        form.addView(TextView(activity).apply { text = summary })
        addSettings(form, status, login)
        if (status.abilities.siren) {
            for (on in listOf(true, false)) {
                form.addView(
                    Button(activity).apply {
                        setAllCaps(false)
                        setText(if (on) R.string.siren_on else R.string.siren_off)
                        setOnClickListener { confirmSiren(login, on) }
                    },
                )
            }
        }
        replace(
            builder()
                .setView(ScrollView(activity).apply { addView(form) })
                .setNegativeButton(android.R.string.cancel, null)
                .create(),
        )
    }

    private fun addSettings(
        form: LinearLayout,
        status: DvripSmartStatus,
        login: Login,
    ) {
        for (field in DvripSmartField.entries) {
            val value = status.editableValue(field) ?: continue
            val label =
                activity.getString(
                    R.string.smart_property,
                    activity.getString(field.label()),
                    display(field, value),
                )
            form.addView(
                Button(activity).apply {
                    setAllCaps(false)
                    text = label
                    setOnClickListener { editValue(login, field, value) }
                },
            )
        }
    }

    private fun display(
        field: DvripSmartField,
        value: Int,
    ): String =
        when {
            field == DvripSmartField.DAY_NIGHT -> activity.getString(nightLabels[value])
            field.toggle() -> flag(value == 1)
            else -> value.toString()
        }

    private fun editValue(
        login: Login,
        field: DvripSmartField,
        expected: Int,
    ) {
        when {
            field == DvripSmartField.DAY_NIGHT -> {
                val options = Array(nightLabels.size) { display(field, it) }
                replace(
                    builder()
                        .setSingleChoiceItems(options, expected) { _, target ->
                            if (target != expected) confirm(login, field, expected, target)
                        }.setNegativeButton(android.R.string.cancel, null)
                        .create(),
                )
            }
            field.toggle() -> confirm(login, field, expected, 1 - expected)
            else -> editNumber(login, field, expected)
        }
    }

    private fun editNumber(
        login: Login,
        field: DvripSmartField,
        expected: Int,
    ) {
        val value =
            EditText(activity).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setSingleLine(true)
                isSaveEnabled = false
                filters = arrayOf(InputFilter.LengthFilter(MAX_SETTING_DIGITS))
                setText(activity.getString(R.string.device_number, expected))
            }
        val dialog =
            builder()
                .setMessage(activity.getString(R.string.smart_range, field.min, field.max))
                .setView(value)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create()
        replace(dialog)?.setOnClickListener {
            val target = value.text.toString().toIntOrNull()
            if (target == null || !field.valid(target) || target == expected) {
                value.error = activity.getString(R.string.smart_invalid_value)
            } else {
                confirm(login, field, expected, target)
            }
        }
    }

    private fun confirm(
        login: Login,
        field: DvripSmartField,
        expected: Int,
        target: Int,
    ) {
        val prompt =
            activity.getString(
                R.string.smart_change_confirm,
                activity.getString(field.label()),
                display(field, expected),
                display(field, target),
            )
        confirmAction(prompt) {
            execute("smart-write", login, request = {
                it.setSmart(login.user, login.password, field, expected, target)
            }) { outcome ->
                val id =
                    when (outcome) {
                        DvripLightingClient.Change.VERIFIED -> R.string.smart_verified
                        DvripLightingClient.Change.NOT_SENT -> R.string.smart_not_sent
                        DvripLightingClient.Change.UNCERTAIN -> R.string.smart_uncertain
                    }
                message(activity.getString(id))
            }
        }
    }

    private fun confirmSiren(
        login: Login,
        on: Boolean,
    ) {
        confirmAction(activity.getString(if (on) R.string.siren_confirm_on else R.string.siren_confirm_off)) {
            execute("siren", login, request = { it.setSiren(login.user, login.password, on) }) { outcome ->
                val id =
                    when (outcome) {
                        DvripLightingClient.SirenResult.ACKNOWLEDGED -> R.string.siren_ack
                        DvripLightingClient.SirenResult.NOT_SENT -> R.string.smart_not_sent
                        DvripLightingClient.SirenResult.UNCERTAIN -> R.string.smart_uncertain
                    }
                message(activity.getString(id))
            }
        }
    }

    private fun confirmAction(
        text: String,
        action: () -> Unit,
    ) {
        val dialog =
            builder()
                .setMessage(text)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create()
        replace(dialog)?.setOnClickListener { action() }
    }
}
