package myicsee.app.camera

import android.content.Context
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.LinearLayout
import kotlin.math.roundToInt

private const val START_ASPECT = 16.0 / 9
private const val START_SHARE = .4
private const val CONTROLS_DP = 144

/** Measure the visible picture, including any selected crop. Do not infer sources or motors from its shape. */
internal class LiveVideoSize(
    context: Context,
) {
    private val controls = LiveLayout.dp(context, CONTROLS_DP)
    private var first: CameraVideoFrame? = null
    private var second: CameraVideoFrame? = null

    fun bind(
        primary: CameraVideoFrame,
        secondary: CameraVideoFrame?,
    ) {
        first = primary
        second = secondary
    }

    fun height(
        grid: View,
        width: Int,
        room: Int,
        focused: Boolean,
    ): Int {
        val aspect = first?.displayAspect
        val primary = (width / (aspect ?: START_ASPECT)).roundToInt()
        val other = second
        val stacked =
            if (other != null && grid is ViewGroup) {
                val secondary = (width / (other.displayAspect ?: START_ASPECT)).roundToInt()
                // In a two-stream grid the captions are real, potentially wrapping TextViews.
                // Match each lens's share of the remaining space to its full-width height.
                first?.weight(primary)
                other.weight(secondary)
                primary + secondary + captions(grid, width)
            } else {
                primary
            }
        if (focused) return room
        val initial = (room * START_SHARE).toInt()
        val maximum = if (aspect == null && other == null) initial else maxOf(initial, room - controls)
        return stacked.coerceAtMost(maximum)
    }

    private fun CameraVideoFrame.weight(pixels: Int) {
        val params = layoutParams as LinearLayout.LayoutParams
        params.weight = pixels.coerceAtLeast(1).toFloat()
    }

    private fun captions(
        grid: ViewGroup,
        width: Int,
    ): Int {
        var height = 0
        for (index in 0 until grid.childCount) {
            val child = grid.getChildAt(index)
            if (child is CameraVideoFrame || child.visibility == View.GONE) continue
            child.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED)
            height += child.measuredHeight
        }
        return height
    }
}
