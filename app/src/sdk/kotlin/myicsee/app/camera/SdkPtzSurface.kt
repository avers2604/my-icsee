package myicsee.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View

/** A temporary touch target on the pan panel only. The underlying player is never modified. */
@SuppressLint("ViewConstructor")
internal class SdkPtzSurface(
    context: Context,
    private val ready: () -> Boolean,
) : View(context), PtzTouch.SwipeSurface {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = LiveLayout.ACCENT
        strokeWidth = LiveLayout.dp(context, 2).toFloat()
        style = Paint.Style.STROKE
    }
    private val shade = Paint().apply { color = 0x48000000 }
    private val radius = LiveLayout.dp(context, 21).toFloat()
    private var pressedAtX = 0f
    private var pressedAtY = 0f
    private var currentX = 0f
    private var currentY = 0f
    private var showing = false
    var region = PtzRegion.FULL
        set(value) {
            field = value
            visibility = if (value == PtzRegion.OFF) GONE else VISIBLE
            invalidate()
        }

    init {
        // Direction and stop keys provide keyboard and TalkBack equivalents.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && !ready()) return false
        return super.dispatchTouchEvent(event)
    }

    override fun accepts(x: Float, y: Float) = hasWindowFocus() && isShown && region.contains(x, y, width, height)

    override fun cue(x: Float, y: Float, endX: Float, endY: Float) {
        showing = true
        pressedAtX = x
        pressedAtY = y
        currentX = endX
        currentY = endY
        invalidate()
    }

    override fun resetCue() {
        showing = false
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        when (region) {
            PtzRegion.TOP -> canvas.drawRect(0f, h / 2f, w, h, shade)
            PtzRegion.BOTTOM -> canvas.drawRect(0f, 0f, w, h / 2f, shade)
            PtzRegion.LEFT -> canvas.drawRect(w / 2f, 0f, w, h, shade)
            PtzRegion.RIGHT -> canvas.drawRect(0f, 0f, w / 2f, h, shade)
            else -> Unit
        }
        if (!showing) return
        canvas.drawCircle(pressedAtX, pressedAtY, radius, shade)
        canvas.drawCircle(pressedAtX, pressedAtY, radius, line)
        canvas.drawLine(pressedAtX, pressedAtY, currentX, currentY, line)
        canvas.drawCircle(currentX, currentY, radius / 2f, line)
    }
}
