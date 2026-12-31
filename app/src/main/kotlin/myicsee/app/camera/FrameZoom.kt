package myicsee.app.camera

import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.max

private const val MAX_ZOOM = 4f
private const val DOUBLE_ZOOM = 2f
private const val RESET_THRESHOLD = 1.04f

/** Digital only. PTZ gestures get exclusive ownership when the motor controls are visible. */
internal class FrameZoom(
    private val frame: CameraVideoFrame,
) {
    var page: ((Int) -> Unit)? = null
    private var single = false
    var enabled = false
    var factor = 1f
        private set
    private var x = 0f
    private var y = 0f
    private val pinch =
        ScaleGestureDetector(
            frame.context,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    zoom(factor * detector.scaleFactor, detector.focusX, detector.focusY)
                    return true
                }

                override fun onScaleEnd(detector: ScaleGestureDetector) {
                    if (factor < RESET_THRESHOLD) reset()
                }
            },
        ).apply { isQuickScaleEnabled = false }

    private val gestures =
        GestureDetector(
            frame.context,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean {
                    single = factor == 1f
                    return true
                }

                override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                    if (!single || factor != 1f || e1 == null || pinch.isInProgress) return false
                    val delta = swipeCamera(e1.x, e2.x - e1.x, e2.y - e1.y, frame.width.toFloat(),
                        frame.resources.displayMetrics.density, e2.eventTime - e1.eventTime)
                    if (delta == 0 || page == null) return false
                    frame.post { if (enabled && frame.isAttachedToWindow && factor == 1f) page?.invoke(delta) }
                    return true
                }

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    single = false
                    if (factor > 1f) reset() else zoom(DOUBLE_ZOOM, e.x, e.y)
                    return true
                }

                override fun onScroll(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    distanceX: Float,
                    distanceY: Float,
                ): Boolean {
                    if (!pinch.isInProgress && factor > 1f && e2.pointerCount == 1) {
                        x -= distanceX
                        y -= distanceY
                        applyScale()
                    }
                    return true
                }
            },
        )

    fun touch(event: MotionEvent): Boolean {
        if (!enabled) return false
        if (event.pointerCount != 1 || event.actionMasked == MotionEvent.ACTION_CANCEL) single = false
        pinch.onTouchEvent(event)
        gestures.onTouchEvent(event)
        return true
    }

    fun reset() {
        factor = 1f
        x = 0f
        y = 0f
        applyScale()
    }

    fun zoom(
        level: Float,
        focusX: Float,
        focusY: Float,
    ) {
        if (!enabled || !level.isFinite()) return
        val next = level.coerceIn(1f, MAX_ZOOM)
        val ratio = next / factor
        x = x * ratio + (focusX - frame.width / 2f) * (1f - ratio)
        y = y * ratio + (focusY - frame.height / 2f) * (1f - ratio)
        factor = next
        applyScale()
    }

    fun applyScale() {
        val output: View = frame.videoOutput
        val maxX = max(0f, (output.width * factor - frame.width) / 2f)
        val maxY = max(0f, (output.height * factor - frame.height) / 2f)
        x = x.coerceIn(-maxX, maxX)
        y = y.coerceIn(-maxY, maxY)
        output.scaleX = factor
        output.scaleY = factor
        output.translationX = x
        output.translationY = y
    }
}
