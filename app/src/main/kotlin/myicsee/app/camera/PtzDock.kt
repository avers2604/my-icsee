package myicsee.app.camera

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.Button
import android.widget.FrameLayout
import myicsee.app.R
import myicsee.app.camera.LiveLayout.dp
import kotlin.math.abs

/** A separate handle translates the control surface. A move of the handle is never a PTZ gesture. */
internal class PtzDock(
    private val stage: FrameLayout,
    private val stopMotion: () -> Unit,
) : View.OnTouchListener {
    private val host = stage.context
    private val handle = Button(host)
    private val slop = ViewConfiguration.get(host).scaledTouchSlop
    private val edge = dp(host, EDGE_DP)
    private val size = dp(host, DIAMETER_DP)
    private val padding = dp(host, MARGIN_DP)
    private var dial: FrameLayout? = null
    private var x = 1f
    private var y = 1f
    private var start: Drag? = null

    private class Drag(
        val rawX: Float,
        val rawY: Float,
        val x: Float,
        val y: Float,
    ) {
        var moved = false
    }

    init {
        stage.addView(handle, square(edge))
        PlayerControls.iconButton(handle, R.drawable.ic_overlay_swap, R.string.overlay_swap)
        bindHandle()
        stage.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                cancel()
                stopMotion()
                place()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility") // Taps and TalkBack both use performClick.
    private fun bindHandle() {
        handle.tooltipText = host.getString(R.string.ptz_dial_drag)
        handle.contentDescription = handle.tooltipText
        handle.visible(false)
        handle.setOnTouchListener(this)
        handle.setOnClickListener {
            stopMotion()
            x = if (x >= HALF) 0f else 1f
            place()
        }
    }

    @SuppressLint("RtlHardcoded") // These are physical offsets on a video surface.
    private fun square(side: Int) = FrameLayout.LayoutParams(side, side, Gravity.TOP or Gravity.LEFT)

    fun show(ring: FrameLayout) {
        cancel()
        dial = ring
        stage.addView(ring, square(size))
        handle.visible(true)
        place()
    }

    fun hide() {
        cancel()
        dial?.let {
            stage.removeView(it)
            // The very same ring is reattached in the regular control panel.
            it.translationX = 0f
            it.translationY = 0f
        }
        dial = null
        handle.visible(false)
    }

    private val roomX get() = (stage.width - size - edge - 2 * padding).coerceAtLeast(0)
    private val roomY get() = (stage.height - size - 2 * padding).coerceAtLeast(0)

    private fun place() {
        val ring = dial ?: return
        val safeLeft = ((stage.width - size - edge) / 2).coerceIn(0, padding)
        val safeTop = ((stage.height - size) / 2).coerceIn(0, padding)
        val left = safeLeft + roomX * x
        val top = safeTop + roomY * y
        ring.translationX = left + edge
        ring.translationY = top
        handle.translationX = left
        handle.translationY = top + (size - edge) / 2f
    }

    private fun cancel() {
        start = null
        handle.isPressed = false
        stage.parent?.requestDisallowInterceptTouchEvent(false)
    }

    @SuppressLint("ClickableViewAccessibility") // performClick on an unmodified single tap.
    override fun onTouch(v: View, e: MotionEvent): Boolean {
        when {
            e.pointerCount != 1 || dial == null -> cancel()
            e.actionMasked == MotionEvent.ACTION_DOWN -> {
                stopMotion()
                stage.parent?.requestDisallowInterceptTouchEvent(true)
                handle.isPressed = true
                start = Drag(e.rawX, e.rawY, x, y)
            }
            e.actionMasked == MotionEvent.ACTION_MOVE -> start?.let { drag(it, e) }
            e.actionMasked == MotionEvent.ACTION_UP -> {
                val click = start?.moved == false
                cancel()
                if (click) v.performClick()
            }
            else -> cancel()
        }
        return true
    }

    private fun drag(
        from: Drag,
        event: MotionEvent,
    ) {
        val dx = event.rawX - from.rawX
        val dy = event.rawY - from.rawY
        if (!from.moved && abs(dx) <= slop && abs(dy) <= slop) return
        from.moved = true
        if (roomX > 0) x = (from.x + dx / roomX).coerceIn(0f, 1f)
        if (roomY > 0) y = (from.y + dy / roomY).coerceIn(0f, 1f)
        place()
    }

    private companion object {
        const val DIAMETER_DP = 160
        const val EDGE_DP = 48
        const val MARGIN_DP = 12
        const val HALF = 0.5f
    }
}
