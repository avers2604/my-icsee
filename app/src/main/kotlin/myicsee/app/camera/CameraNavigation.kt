package myicsee.app.camera

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import myicsee.app.R
import kotlin.math.abs

/** Horizontal gestures start away from system back edges and never follow a pinch or a pan. */
internal fun swipeCamera(
    start: Float, dx: Float, dy: Float, width: Float, density: Float, millis: Long,
): Int {
    if (millis !in 35L..850L || !density.isFinite() || density <= 0f || !width.isFinite() ||
        !dx.isFinite() || !dy.isFinite() || start !in 24f * density..(width - 24f * density)) return 0
    if (abs(dx) < maxOf(64f * density, minOf(132f * density, width * .24f)) || abs(dx) < 2f * abs(dy)) return 0
    return if (dx < 0f) 1 else -1
}

/** The same actions as the accessible previous / next controls below the player. */
internal class CameraNavigation(
    private val host: Activity,
    parent: FrameLayout,
    previous: Button,
    following: Button,
) {
    private val side = LiveLayout.dp(host, 48)
    private val strip = LinearLayout(host).apply {
        gravity = Gravity.CENTER
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        background = GradientDrawable().apply {
            cornerRadius = side / 2f
            setColor(0xB5111923.toInt())
            setStroke(1, 0x55FFFFFF)
        }
        visible(false)
    }
    private fun arrow(icon: String, description: Int, control: Button) = Button(host, null, android.R.attr.borderlessButtonStyle).apply {
        text = icon
        textSize = 25f
        setPadding(0, 0, 0, 0)
        setTextColor(Color.WHITE)
        contentDescription = host.getString(description)
        setOnClickListener { if (control.isEnabled) control.performClick() }
        strip.addView(this, side, side)
    }
    private val left = arrow("‹", R.string.arc28_previous, previous)
    private val count = TextView(host).apply {
        setTextColor(Color.WHITE)
        textSize = 14f
        gravity = Gravity.CENTER
        strip.addView(this)
    }
    private val right = arrow("›", R.string.arc28_next, following)
    init {
        parent.addView(strip, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, side, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        ).apply { bottomMargin = side / 3 })
    }
    fun display(selected: Int, size: Int, allowed: Boolean) {
        strip.visible(allowed && size > 1)
        if (!allowed || size <= 1) return
        count.text = "${selected + 1} / $size"
        count.contentDescription = host.getString(R.string.arc28_navi, selected + 1, size)
        left.isEnabled = selected > 0
        right.isEnabled = selected < size - 1
        left.alpha = if (left.isEnabled) 1f else .3f
        right.alpha = if (right.isEnabled) 1f else .3f
    }
}
