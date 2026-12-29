package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import myicsee.app.R

internal enum class RepairOption { PROFILES, EDIT, COMPATIBILITY, RESET }

internal class StreamRepairDialog(
    private val host: Activity,
    private val owner: CameraProfile,
    private val stream: LiveCameraStream,
    private val selected: (RepairOption) -> Unit,
) : AutoCloseable {
    private var dialog: AlertDialog? = null

    fun show() {
        val body =
            LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                val pad = LiveLayout.dp(host, StreamRepair.FORM_PADDING)
                setPadding(pad, 0, pad, pad)
            }
        stream.lastFailure?.let { code -> body.addView(TextView(host).apply { setText(code) }) }
        if (owner.hasOnvif()) body.option(R.string.repair_profiles, RepairOption.PROFILES)
        if (!owner.hasSecondLens()) {
            body.option(if (owner.hasOnvif()) R.string.repair_change_login else R.string.repair_edit, RepairOption.EDIT)
        }
        if (!LiveFailure.accessIssue(stream.lastFailure)) {
            val label = if (stream.compatible) R.string.repair_standard else R.string.repair_compatibility
            body.option(label, RepairOption.COMPATIBILITY)
            body.addView(TextView(host).apply { setText(R.string.repair_compat_hint) })
        }
        if (stream.quality != null) body.option(R.string.repair_reset, RepairOption.RESET)
        val title =
            if (owner.hasSecondLens()) {
                host.getString(R.string.repair_lens, stream.index + 1)
            } else {
                host.getString(R.string.repair_title)
            }
        dialog =
            AlertDialog
                .Builder(host)
                .setTitle(title)
                .setView(ScrollView(host).apply { addView(body) })
                .setNegativeButton(android.R.string.cancel, null)
                .show()
    }

    private fun LinearLayout.option(
        label: Int,
        action: RepairOption,
    ) {
        addView(
            Button(host).apply {
                isAllCaps = false
                setText(label)
                setOnClickListener {
                    close()
                    selected(action)
                }
            },
        )
    }

    override fun close() {
        dialog?.dismiss()
        dialog = null
    }
}
