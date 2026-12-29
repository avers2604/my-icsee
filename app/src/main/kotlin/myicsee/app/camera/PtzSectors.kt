package myicsee.app.camera

import android.view.View
import android.view.ViewGroup
import myicsee.app.camera.OnvifMediaCodec.Direction
import kotlin.math.abs

/** Directions use physical coordinates, independent of layout direction or video cropping. */
internal object PtzSectors {
    private const val STOP_INDEX = 2
    private const val DRAG_DP = 24
    private const val HYSTERESIS = 1.22f

    fun dial(
        button: View,
        x: Float,
        y: Float,
        old: Direction?,
    ): Direction? {
        val ring = button.parent as? ViewGroup ?: return null
        val radius = ring.width / 2f
        val dx = x + button.left - radius
        val dy = y + button.top - ring.height / 2f
        val center = ring.getChildAt(STOP_INDEX).width / 2f
        if (dx * dx + dy * dy !in center * center..radius * radius) return null
        return sector(dx, dy, old)
    }

    fun swipe(
        frame: View,
        dx: Float,
        dy: Float,
        old: Direction?,
    ): Direction? {
        val slop = LiveLayout.dp(frame.context, DRAG_DP)
        if (abs(dx) < slop && abs(dy) < slop) return null
        return sector(dx, dy, old)
    }

    // Retain the current axis near diagonals to avoid churn between two neighbouring sectors.
    private fun sector(
        dx: Float,
        dy: Float,
        old: Direction?,
    ): Direction {
        val horizontal =
            when (old) {
                Direction.LEFT, Direction.RIGHT -> abs(dx) * HYSTERESIS >= abs(dy)
                Direction.UP, Direction.DOWN -> abs(dx) > abs(dy) * HYSTERESIS
                null -> abs(dx) >= abs(dy)
            }
        return if (horizontal) {
            if (dx < 0f) Direction.LEFT else Direction.RIGHT
        } else {
            if (dy < 0f) Direction.UP else Direction.DOWN
        }
    }
}
