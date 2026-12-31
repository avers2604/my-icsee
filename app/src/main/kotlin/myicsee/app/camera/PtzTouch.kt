package myicsee.app.camera

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import myicsee.app.camera.OnvifMediaCodec.Direction

/**
 * One pointer owns the motor. Changing sector releases the current hold; only a confirmed
 * Stop may continue the still-live gesture. No movement survives UP, CANCEL or a timeout.
 */
@Suppress("TooManyFunctions")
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

    interface VariableMotor : Motor {
        val speedLimit: Int
        fun start(direction: Direction, rate: Int): Boolean
    }

    interface SwipeSurface {
        fun accepts(x: Float, y: Float): Boolean
        fun cue(x: Float, y: Float, endX: Float, endY: Float)
        fun resetCue()
    }

    private val arrows = mutableMapOf<Direction, Button>()
    private val main = Handler(Looper.getMainLooper())
    private val end = Runnable { release() }
    private var video: View? = null
    val surface: View? get() = video
    val live: Boolean get() = motor.continuous()
    private var owner: View? = null
    private var pointer = -1
    private var originX = 0f
    private var originY = 0f
    private var selected: Button? = null
    private var switchingTo: Direction? = null
    private var rate = 0
    private var changeAt = 0L
    private var expires = 0L

    // A short hold is one command, including on the floating video surface.
    var duration = PtzDuration.STANDARD
        set(value) {
            if (value != field) release()
            field = value
        }
    var shortHold = false
        set(value) {
            if (value != field) release()
            field = value
        }

    @SuppressLint("ClickableViewAccessibility")
    fun install(
        panel: LinearLayout,
        actions: MutableList<Button>,
    ): Button {
        dispose()
        val base = actions.size
        val halt = PtzPad.add(panel, actions) {}
        val order = listOf(Direction.UP, Direction.LEFT, null, Direction.RIGHT, Direction.DOWN)
        order.forEachIndexed { index, direction ->
            val button = actions[base + index]
            if (direction == null) {
                button.setOnClickListener { if (owner != null) release() else motor.stop() }
                // Stop immediately, even if a second finger holds the central button down.
                button.setOnTouchListener { target, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) target.performClick()
                    true
                }
            } else {
                arrows[direction] = button
                button.tag = direction
                button.setOnTouchListener(this)
                button.addOnAttachStateChangeListener(this)
                button.setOnClickListener { clickDirection(button, direction) }
            }
        }
        return halt
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attachVideo(surface: View?) {
        if (video === surface) return
        release()
        video?.setOnTouchListener(null)
        video?.removeOnAttachStateChangeListener(this)
        video = surface
        surface?.setOnTouchListener(this)
        surface?.addOnAttachStateChangeListener(this)
    }

    @SuppressLint("ClickableViewAccessibility")
    fun dispose() {
        release()
        attachVideo(null)
        arrows.values.forEach {
            it.setOnTouchListener(null)
            it.removeOnAttachStateChangeListener(this)
        }
        arrows.clear()
    }

    /** Accessibility, keyboard and switch clicks never start an unbounded movement. */
    private fun clickDirection(
        button: Button,
        direction: Direction,
    ) {
        when {
            owner != null -> release()
            !motor.continuous() -> motor.step(direction)
            else -> {
                owner = button
                move(direction, if (shortHold) duration.ms.toLong() else PtzPulse.TAP_MS.toLong())
            }
        }
    }

    private fun move(
        direction: Direction,
        limit: Long = if (shortHold) duration.ms.toLong() else HOLD_MS,
    ) {
        val button = arrows[direction]
        if (button == null || !button.isEnabled) {
            clear()
            return
        }
        val started = if (rate > 0 && motor is VariableMotor) motor.start(direction, rate) else motor.start(direction)
        if (!started) {
            clear()
            return
        }
        selected = button
        button.isPressed = true
        button.isSelected = true
        if (expires == 0L) {
            expires = SystemClock.uptimeMillis() + limit
            if (!main.postAtTime(end, expires)) release()
        }
    }

    // performClick is reserved for accessibility. Firing it after UP would cause a second move.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(
        v: View,
        event: MotionEvent,
    ): Boolean {
        if (!motor.continuous()) {
            release()
            return false
        }
        when {
            event.flags and MotionEvent.FLAG_WINDOW_IS_OBSCURED != 0 -> release()
            event.actionMasked == MotionEvent.ACTION_DOWN && owner == null -> begin(v, event)
            event.actionMasked != MotionEvent.ACTION_MOVE || owner !== v -> release()
            event.pointerCount != 1 || event.getPointerId(0) != pointer -> release()
            v === video && !inFrame(v, event) -> release()
            else -> drag(v, event)
        }
        return true
    }

    private fun inFrame(
        frame: View,
        event: MotionEvent,
    ): Boolean = if (frame is SwipeSurface) {
        frame.accepts(event.x, event.y)
    } else {
        event.x in 0f..<frame.width.toFloat() && event.y in 0f..<frame.height.toFloat()
    }

    private fun begin(
        v: View,
        event: MotionEvent,
    ) {
        if (event.pointerCount != 1 || arrows.values.none { it.isEnabled }) return
        if (v === video && !inFrame(v, event)) return
        owner = v
        pointer = event.getPointerId(0)
        originX = event.x
        originY = event.y
        v.parent?.requestDisallowInterceptTouchEvent(true)
        if (v !== video) move(v.tag as Direction)
        else (v as? SwipeSurface)?.cue(originX, originY, originX, originY)
    }

    private fun drag(
        v: View,
        event: MotionEvent,
    ) {
        val old = switchingTo ?: selected?.tag as? Direction
        val next =
            if (v === video) {
                PtzSectors.swipe(v, event.x - originX, event.y - originY, old)
            } else {
                PtzSectors.dial(v, event.x, event.y, old)
            }
        (v as? SwipeSurface)?.cue(originX, originY, event.x, event.y)
        val requested = if (v === video && motor is VariableMotor && !shortHold && next != null) {
            val distance = maxOf(kotlin.math.abs(event.x - originX), kotlin.math.abs(event.y - originY))
            PtzDrag.rate(distance / v.resources.displayMetrics.density, motor.speedLimit, rate)
        } else 0
        if (next == old && requested == rate) return
        rate = requested
        when {
            next == null || arrows[next]?.isEnabled != true -> release()
            old == null -> move(next)
            shortHold -> release()
            else -> {
                switchingTo = next
                changeAt = SystemClock.uptimeMillis()
                if (selected != null) {
                    unselect()
                    motor.release()
                }
            }
        }
    }

    /** An expired hold, rejected Stop or stale direction must never restart the motor. */
    fun stopped(acknowledged: Boolean) {
        val next = switchingTo
        val now = SystemClock.uptimeMillis()
        val timely = now < expires && now - changeAt <= CHANGE_WINDOW_MS
        if (!acknowledged || next == null || !timely) {
            clear()
            return
        }
        switchingTo = null
        move(next)
    }

    fun release() {
        val wasMoving = selected != null
        clear()
        if (wasMoving) motor.release()
    }

    private fun unselect() {
        selected?.isPressed = false
        selected?.isSelected = false
        selected = null
    }

    fun clear() {
        main.removeCallbacks(end)
        unselect()
        owner?.parent?.requestDisallowInterceptTouchEvent(false)
        (owner as? SwipeSurface)?.resetCue()
        rate = 0
        owner = null
        pointer = -1
        switchingTo = null
        expires = 0L
    }

    override fun onViewDetachedFromWindow(v: View) = release()

    override fun onViewAttachedToWindow(v: View) = Unit

    private companion object {
        const val HOLD_MS = PtzPulse.HOLD_SECONDS * 1000L
        const val CHANGE_WINDOW_MS = 500L
    }
}
