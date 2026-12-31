package myicsee.app.camera

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import myicsee.core.DetectionOverlayTransform
import myicsee.core.LocalObservationMailbox
import myicsee.core.LocalPreviewPolicy
import myicsee.core.NormalizedBox
import myicsee.core.PersonObservation

// LocalObservationDelivery accepts ages through 500 ms, inclusive. Use capture time,
// never inference completion time, to schedule the first stale millisecond.
internal fun visionExpiryDelay(captured: Long, now: Long) = (501L - (now - captured)).coerceAtLeast(0L)

/** Non-interactive overlay. Owner must provide actual measured video geometry and stop on
 * background, lens change or playback loss. No surface readback or camera command path.
 * Capture timestamps MUST be verified elapsedRealtime milliseconds.
 */
internal class LocalPersonOverlay(
    context: Context,
) : View(context) {
    private val policy = LocalPreviewPolicy()
    private val mailbox = LocalObservationMailbox()
    private val main = Handler(Looper.getMainLooper())
    private var presented: NormalizedBox? = null
    private val expire = Runnable { present(null) }
    private val handoffLock = Any()
    private var scheduled = false
    private val drain =
        Runnable {
            val latest =
                synchronized(handoffLock) {
                    scheduled = false
                    mailbox.take()
                }
            if (latest != null) {
                deliver(latest.epoch, latest.capturedMs, latest.result)
            }
        }
    private val outline =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xff39d98a.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 2f * resources.displayMetrics.density
        }
    private val shadow =
        Paint(outline).apply {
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
        synchronized(handoffLock) {
            policy.start(epoch)
            mailbox.start(epoch)
            main.removeCallbacks(drain)
            scheduled = false
        }
        present(null)
    }

    fun geometry(value: DetectionOverlayTransform?) {
        mainThread()
        policy.geometry(value)
        present(null)
    }

    /** Worker entry point. Coalesce pending metadata; at most one queued drain per view.
     * A true return is admission to the mailbox, not actual rendering.
     */
    fun submit(
        epoch: Long,
        capturedMs: Long,
        result: PersonObservation,
    ): Boolean =
        synchronized(handoffLock) {
            if (!mailbox.offer(epoch, capturedMs, result)) return@synchronized false
            if (!scheduled) {
                scheduled = main.post(drain)
                if (!scheduled) {
                    mailbox.stop()
                    return@synchronized false
                }
            }
            true
        }

    private fun deliver(
        epoch: Long,
        capturedMs: Long,
        result: PersonObservation,
    ) {
        mainThread()
        val now = SystemClock.elapsedRealtime()
        val next = policy.accept(epoch, capturedMs, now, result) ?: return
        present(next.box)
        if (next.box != null) main.postDelayed(expire, visionExpiryDelay(capturedMs, now))
    }

    private fun present(box: NormalizedBox?) {
        main.removeCallbacks(expire)
        if (presented != box) {
            presented = box
            invalidate()
        }
    }

    fun stop() {
        mainThread()
        synchronized(handoffLock) {
            policy.stop()
            mailbox.stop()
            main.removeCallbacks(drain)
            scheduled = false
        }
        present(null)
    }

    override fun onSizeChanged(
        w: Int,
        h: Int,
        oldw: Int,
        oldh: Int,
    ) {
        super.onSizeChanged(w, h, oldw, oldh)
        geometry(null)
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val box = policy.current(SystemClock.elapsedRealtime()).box ?: run {
            presented = null
            return
        }
        val left = box.left * width
        val top = box.top * height
        val right = box.right * width
        val bottom = box.bottom * height
        canvas.drawRect(left, top, right, bottom, shadow)
        canvas.drawRect(left, top, right, bottom, outline)
    }

    private fun mainThread() = check(Looper.myLooper() == Looper.getMainLooper())
}
