package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.content.DialogInterface
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import myicsee.app.R

/** Rendered frames only tell us whether two feeds opened. They cannot identify physical lenses. */
internal data class PtzLensState(
    val paired: Boolean,
    val together: Boolean,
    val firstFrame: Boolean,
    val secondFrame: Boolean,
    val cropped: Boolean,
) {
    enum class Mode { CROP, SINGLE, SEPARATE, BOTH, MISSING }

    val mode: Mode
        get() = when {
            !paired && cropped -> Mode.CROP
            !paired -> Mode.SINGLE
            !together -> Mode.SEPARATE
            firstFrame && secondFrame -> Mode.BOTH
            else -> Mode.MISSING
        }

    private fun explanation(host: Activity): String =
        when (mode) {
            Mode.SINGLE -> host.getString(R.string.ptz20_unpaired)
            Mode.CROP -> host.getString(R.string.ptz20_crop)
            Mode.SEPARATE -> host.getString(R.string.ptz20_single)
            Mode.BOTH -> host.getString(R.string.ptz20_both)
            Mode.MISSING -> host.getString(
                R.string.ptz20_missing,
                host.getString(if (firstFrame) R.string.ptz20_yes else R.string.ptz20_no),
                host.getString(if (secondFrame) R.string.ptz20_yes else R.string.ptz20_no),
            )
        }

    fun dialog(
        host: Activity,
        prefs: PtzCalibration,
        scope: String,
        state: () -> PtzLensState,
    ): AlertDialog {
        val key = "lenses:$scope"
        val options = listOf(
            R.string.ptz20_different, R.string.ptz20_duplicate, R.string.ptz20_moves_first,
            R.string.ptz20_moves_second, R.string.ptz20_both_move, R.string.ptz20_unclear,
        )
        val last = prefs.read(key)?.toIntOrNull()?.let { options.getOrNull(it) }
        val panel = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            val pad = LiveLayout.dp(host, 16)
            setPadding(pad, pad, pad, pad)
            addView(TextView(host).apply { text = explanation(host) })
            if (last != null) {
                addView(TextView(host).apply { text = host.getString(R.string.ptz20_last, host.getString(last)) })
            }
        }
        val choices = RadioGroup(host)
        val dialog = AlertDialog.Builder(host)
            .setTitle(R.string.ptz20_lenses)
            .setView(ScrollView(host).apply { addView(panel) })
            .setNegativeButton(android.R.string.cancel, null)
        if (mode == Mode.BOTH) {
            options.forEachIndexed { index, label ->
                choices.addView(RadioButton(host).apply {
                    id = android.view.View.generateViewId()
                    tag = index
                    setText(label)
                })
            }
            panel.addView(choices)
            dialog.setPositiveButton(R.string.ptz20_note) { _, _ ->
                val selected = choices.findViewById<RadioButton>(choices.checkedRadioButtonId)
                if (state().mode == Mode.BOTH && selected != null) prefs.remember(key, selected.tag.toString())
            }
        }
        if (last != null) dialog.setNeutralButton(R.string.ptz20_clear) { _, _ -> prefs.remember(key, null) }
        return dialog.show().also {
            if (mode == Mode.BOTH) {
                val save = it.getButton(DialogInterface.BUTTON_POSITIVE)
                save.isEnabled = false
                choices.setOnCheckedChangeListener { _, _ -> save.isEnabled = state().mode == Mode.BOTH }
            }
        }
    }
}
