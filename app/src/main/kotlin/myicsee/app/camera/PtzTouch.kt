package myicsee.app.camera

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import myicsee.app.camera.OnvifMediaCodec.Direction

/** A single pointer owns the motor. Never queue a new direction behind a Stop. */
internal class PtzTouch(
    private val motor: Motor,
) : View.OnTouchListener,
    View.OnAttachStateChangeListener {
    interface Motor {
        fun start(direction: Direction): Boolean

        fun release()

        fun stop()

        fun continuous(): Boolean = true

        fun step(direction: Direction) = Unit
    }

    private var held: Button? = null
    private var pointer = -1
    private val tapEnd = Runnable { release() }

    // Each button has its own accessible click action below.
    @SuppressLint("ClickableViewAccessibility")
    fun install(
        panel: LinearLayout,
        actions: MutableList<Button>,
    ): Button {
        val base = actions.size
        val halt = PtzPad.add(panel, actions) {}
        val order = listOf(Direction.UP, Direction.LEFT, null, Direction.RIGHT, Direction.DOWN)
        order.forEachIndexed { index, direction ->
            val button = actions[base + index]
            if (direction == null) {
                button.setOnClickListener { if (held != null) release() else motor.stop() }
            } else {
                button.tag = direction
                button.setOnTouchListener(this)
                button.addOnAttachStateChangeListener(this)
                button.setOnClickListener { clickDirection(button, direction) }
            }
        }
        return halt
    }

    /** Accessibility, keyboard and switch clicks never start an unbounded movement. */
    private fun clickDirection(
        button: Button,
        direction: Direction,
    ) {
        if (!motor.continuous()) {
            motor.step(direction)
        } else if (begin(button, -1) && !button.postDelayed(tapEnd, PtzPulse.TAP_MS.toLong())) {
            release()
        }
    }

    private fun begin(
        button: Button,
        id: Int,
    ): Boolean {
        if (held != null) {
            release()
            return false
        }
        if (!button.isEnabled || !motor.start(button.tag as Direction)) return false
        held = button
        pointer = id
        button.isPressed = true
        button.isSelected = true
        button.parent?.requestDisallowInterceptTouchEvent(true)
        return true
    }

    // performClick is reserved for accessibility. Firing it after UP would cause a second move.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(
        v: View,
        event: MotionEvent,
    ): Boolean {
        if (!motor.continuous()) return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            begin(v as Button, event.getPointerId(0))
        } else if (held === v && !inside(v, event)) {
            release()
        }
        return true
    }

    private fun inside(
        v: View,
        event: MotionEvent,
    ): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_MOVE || event.pointerCount != 1) return false
        if (event.getPointerId(0) != pointer) return false
        return event.x in 0f..<v.width.toFloat() && event.y in 0f..<v.height.toFloat()
    }

    fun release() {
        if (held == null) return
        clear()
        motor.release()
    }

    fun clear() {
        val button = held ?: return
        held = null
        button.removeCallbacks(tapEnd)
        button.isPressed = false
        button.isSelected = false
        button.parent?.requestDisallowInterceptTouchEvent(false)
    }

    override fun onViewDetachedFromWindow(v: View) {
        if (held === v) release()
    }

    override fun onViewAttachedToWindow(v: View) = Unit
}
