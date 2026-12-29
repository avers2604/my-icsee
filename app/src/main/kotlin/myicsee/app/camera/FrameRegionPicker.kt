package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.widget.LinearLayout
import android.widget.TextView
import myicsee.app.R

/** Preferences contain only a random local camera ID and the selected client-side viewport. */
internal class FrameRegionPicker(
    activity: Activity,
    region: FrameRegion,
    select: (FrameRegion) -> Unit,
) : AutoCloseable {
    private val dialog: AlertDialog

    init {
        val options =
            listOf(
                R.string.frame_whole to FrameRegion.FULL,
                R.string.frame_stacked to if (region.stacked) region else FrameRegion.TOP,
                R.string.frame_side_by_side to if (region.split && !region.stacked) region else FrameRegion.LEFT,
            )
        val title =
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                val padding = LiveLayout.dp(activity, TITLE_PADDING)
                setPadding(padding, padding, padding, 0)
                addView(
                    TextView(activity).apply {
                        setText(R.string.frame_title)
                        setTextColor(LiveLayout.TEXT)
                        textSize = TITLE_SIZE
                        isAccessibilityHeading = true
                    },
                )
                addView(
                    TextView(activity).apply {
                        setText(R.string.frame_hint)
                        setTextColor(LiveLayout.SUBTLE)
                        setPadding(0, padding / 2, 0, 0)
                    },
                )
            }
        dialog =
            AlertDialog
                .Builder(activity)
                .setCustomTitle(title)
                .setSingleChoiceItems(
                    options.map { activity.getText(it.first) }.toTypedArray(),
                    options.indexOfFirst { it.second == region },
                ) { alert, which ->
                    alert.dismiss()
                    select(options[which].second)
                }.setNegativeButton(R.string.cancel, null)
                .show()
    }

    override fun close() = dialog.dismiss()

    companion object {
        private const val PREFS = "video_frame_region"
        private const val TITLE_PADDING = 20
        private const val TITLE_SIZE = 19f

        private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        fun load(
            context: Context,
            id: String,
        ): FrameRegion = FrameRegion.restore(prefs(context).getString(id, null))

        fun save(
            context: Context,
            id: String,
            region: FrameRegion,
        ) {
            if (region.split) prefs(context).edit().putString(id, region.name).apply() else forget(context, id)
        }

        fun forget(
            context: Context,
            id: String,
        ) = prefs(context).edit().remove(id).apply()
    }
}
