package myicsee.app.camera

import android.os.SystemClock
import android.view.Gravity
import android.widget.Button
import android.widget.FrameLayout
import myicsee.app.R
import kotlin.math.roundToInt

/** One view per candidate, positioned on actual unzoomed video bounds. */
internal class VisionChoiceButtons(private val frame: CameraVideoFrame, private val choice: VisionChoice) {
    private val buttons = mutableListOf<Button>()
    private val side = LiveLayout.dp(frame.context, 48)
    private val expire = Runnable { clear() }

    private fun clear() {
        frame.removeCallbacks(expire)
        buttons.forEach { it.visible(false) }
    }

    fun update() {
        val people = choice.offers
        val surface = frame.surface
        val now = SystemClock.elapsedRealtime()
        if (people.isEmpty() || now - people.first().captured !in 0L..500L || frame.zoom.factor != 1f) {
            clear()
            return
        }
        for ((i, candidate) in people.withIndex()) {
            val button = buttons.getOrNull(i) ?: Button(frame.context).apply {
                isSaveEnabled = false
                filterTouchesWhenObscured = true
                setPadding(0, 0, 0, 0)
                frame.addView(this, FrameLayout.LayoutParams(side, side, Gravity.TOP or Gravity.LEFT))
                buttons.add(this)
            }
            val box = candidate.box
            button.x = (surface.left + surface.width * (box.left + box.right) / 2f - side / 2f)
                .coerceIn(0f, (frame.width - side).coerceAtLeast(0).toFloat())
            button.y = (surface.top + surface.height * (box.top + box.bottom) / 2f - side / 2f)
                .coerceIn(0f, (frame.height - side).coerceAtLeast(0).toFloat())
            button.text = (i + 1).toString()
            button.contentDescription = frame.context.getString(R.string.vision29_target, i + 1,
                (50 * (box.left + box.right)).roundToInt())
            button.visible(true)
            if (!button.isPressed) button.setOnClickListener {
                if (frame.hasWindowFocus() && frame.isShown && frame.zoom.factor == 1f &&
                    choice.pick(candidate, SystemClock.elapsedRealtime())
                ) clear()
            }
        }
        for (i in people.size until buttons.size) buttons[i].visible(false)
        frame.removeCallbacks(expire)
        frame.postDelayed(expire, visionExpiryDelay(people.first().captured, now))
    }

    fun close() {
        clear()
        buttons.forEach { frame.removeView(it) }
        buttons.clear()
    }
}
