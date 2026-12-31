package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import myicsee.app.R

/** Bind a role only to the authenticated live SDK channel. No probes or test movements on entry. */
internal class SdkPtzGuide(
    private val host: Activity,
    calibration: PtzCalibration,
    device: String,
    private val channel: Int,
) {
    private val prefs = calibration
    private val key = PtzViewRole.key(device, channel)
    private val titles = host.resources.getStringArray(R.array.ptz28_roles)
    var role = PtzViewRole.restore(prefs.read(key))
        private set
    var observedStop = false

    fun title() = host.getString(
        R.string.ptz28_lens,
        channel + 1,
        role?.let { titles[it.ordinal] } ?: host.getString(R.string.ptz28_unassigned),
    )

    fun choose(available: () -> Boolean, changed: () -> Unit): AlertDialog {
        val choices = RadioGroup(host)
        val confirm = CheckBox(host).apply { setText(R.string.ptz28_observed) }
        val panel = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            val space = LiveLayout.dp(host, 18)
            setPadding(space, space / 2, space, space / 2)
            addView(TextView(host).apply {
                text = host.getString(R.string.ptz28_how, channel + 1)
                if (!observedStop) append("\n\n" + host.getString(R.string.ptz28_test))
            })
            addView(choices)
            addView(confirm)
        }
        PtzViewRole.entries.forEach { option ->
            choices.addView(RadioButton(host).apply {
                id = View.generateViewId()
                text = titles[option.ordinal]
                tag = option
                isEnabled = option.allowed(true, true, observedStop)
                minHeight = LiveLayout.dp(host, 48)
            })
        }
        val builder = AlertDialog.Builder(host)
            .setTitle(R.string.ptz28_title)
            .setView(ScrollView(host).apply { addView(panel) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.ptz28_bind, null)
        if (role != null) {
            builder.setNeutralButton(R.string.ptz20_clear) { _, _ ->
                if (available()) applyRole(null, changed)
            }
        }
        val dialog = builder.show()
        val bind: Button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        fun selected() = choices.findViewById<RadioButton>(choices.checkedRadioButtonId)?.tag as? PtzViewRole
        fun canBind() = selected()?.allowed(available(), true, observedStop) == true && confirm.isChecked
        bind.filterTouchesWhenObscured = true
        bind.isEnabled = false
        confirm.setOnCheckedChangeListener { _, _ -> bind.isEnabled = canBind() }
        choices.setOnCheckedChangeListener { _, _ ->
            confirm.isChecked = false
            bind.isEnabled = false
        }
        bind.setOnClickListener {
            if (canBind()) {
                applyRole(selected(), changed)
                dialog.dismiss()
            }
        }
        return dialog
    }

    private fun applyRole(value: PtzViewRole?, changed: () -> Unit) {
        role = value
        prefs.remember(key, value?.name)
        observedStop = false
        changed()
    }
}
