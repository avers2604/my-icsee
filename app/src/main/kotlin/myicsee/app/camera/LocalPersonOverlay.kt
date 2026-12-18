package myicsee.app.camera

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Looper
import android.os.SystemClock
import android.view.View
import myicsee.core.DetectionOverlayTransform
import myicsee.core.LocalPreviewPolicy
import myicsee.core.PersonObservation

/** Non-interactive overlay. Owner must provide actual measured video geometry and stop on
 * background, lens change or playback loss. No surface readback or camera command path.
 * Capture timestamps MUST be verified elapsedRealtime milliseconds.
 */
internal class LocalPersonOverlay(context: Context) : View(context) {
    private val policy = LocalPreviewPolicy()
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xff39d98a.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2f * resources.displayMetrics.density
    }
    private val shadow = Paint(outline).apply {
        color = 0xcc000000.toInt()
        strokeWidth = outline.strokeWidth * 2f
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun start(epoch: Long) {
        mainThread()
        policy.start(epoch)
        invalidate()
    }

    fun geometry(value: DetectionOverlayTransform?) {
        mainThread()
        policy.geometry(value)
        invalidate()
    }

    fun deliver(epoch: Long, capturedMs: Long, result: PersonObservation) {
        mainThread()
        if (policy.accept(epoch, capturedMs, SystemClock.elapsedRealtime(), result) != null) invalidate()
    }

    fun stop() {
        mainThread()
        policy.stop()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        policy.geometry(null)
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val box = policy.current(SystemClock.elapsedRealtime()).box ?: return
        val left = box.left * width
        val top = box.top * height
        val right = box.right * width
        val bottom = box.bottom * height
        canvas.drawRect(left, top, right, bottom, shadow)
        canvas.drawRect(left, top, right, bottom, outline)
        // Redraw even when the worker goes silent; do not keep a stale rectangle.
        postInvalidateDelayed(50)
    }

    private fun mainThread() = check(Looper.myLooper() == Looper.getMainLooper())
}
