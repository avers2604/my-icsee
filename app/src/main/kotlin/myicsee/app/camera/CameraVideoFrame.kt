package myicsee.app.camera

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Matrix
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import myicsee.core.DetectionOverlayTransform
import myicsee.core.PixelBounds
import kotlin.math.abs

private const val INITIAL_ASPECT = 16.0 / 9
private const val MIN_ASPECT = 0.1
private const val MAX_ASPECT = 10.0
private const val CHANGE_THRESHOLD = 0.001
private const val QUARTER_TURN = 90
private const val FULL_TURN = 360

/** Surface fits the reported display aspect without stretching or copying frames. */
internal class CameraVideoFrame(
    context: Context,
) : FrameLayout(context) {
    @JvmField
    val surface = SurfaceView(context)
    val zoom by lazy { FrameZoom(this) }
    var visionStop: android.widget.Button? = null
    var onAspectChanged: ((Double) -> Unit)? = null
    val displayAspect: Double? get() = if (videoSizeKnown) region.aspect(aspect) else null
    var region = FrameRegion.FULL
        private set
    var texture: TextureView? = null
        private set
    val videoOutput: View get() = texture ?: surface
    private val transform = Matrix()
    private var aspect = INITIAL_ASPECT
    private var videoSizeKnown = false
    private var analysisOverlay: LocalPersonOverlay? = null
    private var analysisRotation = 0
    private var analysisMirror = false
    private var lastBounds: PixelBounds? = null
    private var overlayWidth = 0
    private var overlayHeight = 0
    private var analysisRetired: Runnable? = null

    init {
        setBackgroundColor(Color.BLACK)
        addView(surface, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
    }

    /** Use a texture only when the viewer explicitly wants a crop. Keep one decoder and one source. */
    fun selectRegion(next: FrameRegion) {
        if (next == region) return
        clearAnalysisOverlay()
        region = next
        if (next.cropped && texture == null) {
            texture =
                TextureView(context).also {
                    addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
                }
            surface.visibility = GONE
        } else if (!next.cropped) {
            texture?.let { removeView(it) }
            texture = null
            surface.visibility = VISIBLE
        }
        requestLayout()
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = zoom.touch(event) || super.onTouchEvent(event)

    fun videoSize(
        width: Int,
        height: Int,
        pixelRatio: Float,
    ) {
        val next = width.toDouble() * pixelRatio / height
        if (width <= 0 || height <= 0 || next !in MIN_ASPECT..MAX_ASPECT) {
            resetAnalysisVideo()
            return
        }
        val changed = !videoSizeKnown || abs(next - aspect) > CHANGE_THRESHOLD
        videoSizeKnown = true
        if (changed) {
            aspect = next
            onAspectChanged?.invoke(region.aspect(next))
            requestLayout()
        }
    }

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val fit = CameraGridPolicy.fit(measuredWidth, measuredHeight, region.aspect(aspect))
        videoOutput.measure(
            MeasureSpec.makeMeasureSpec(fit[0], MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(fit[1], MeasureSpec.EXACTLY),
        )
    }

    /** Source and orientation changes require a fresh session epoch. No inference starts here. */
    fun attachAnalysisOverlay(
        overlay: LocalPersonOverlay?,
        epoch: Long,
        rotation: Int,
        mirror: Boolean,
        onRetired: Runnable?,
    ): Boolean {
        requirePreviewThread()
        val sourceReady = context is Activity && videoSizeKnown && !region.cropped && epoch > 0
        val validRotation = rotation in 0 until FULL_TURN && rotation % QUARTER_TURN == 0
        val attachable = sourceReady && validRotation && overlay?.parent == null
        if (!attachable || overlay == null || onRetired == null) return false
        overlay.start(epoch)
        clearAnalysisOverlay()
        analysisOverlay = overlay
        analysisRotation = rotation
        analysisMirror = mirror
        analysisRetired = onRetired
        var attached = false
        try {
            addView(
                overlay,
                LayoutParams(
                    LayoutParams.MATCH_PARENT,
                    LayoutParams.MATCH_PARENT,
                    Gravity.TOP or Gravity.START,
                ),
            )
            attached = true
        } finally {
            if (!attached) clearAnalysisOverlay()
        }
        requestLayout()
        return true
    }

    /** Retire display and notify its session owner exactly once, without joining the worker. */
    fun clearAnalysisOverlay() {
        requirePreviewThread()
        val old = analysisOverlay
        val retired = analysisRetired
        analysisOverlay = null
        analysisRetired = null
        lastBounds = null
        if (old != null) {
            try {
                old.stop()
                removeView(old)
            } finally {
                retired?.run()
            }
        }
    }

    /** A retired controller cannot detach another controller's overlay. */
    fun clearAnalysisOverlay(expected: LocalPersonOverlay) {
        requirePreviewThread()
        if (analysisOverlay === expected) clearAnalysisOverlay()
    }

    fun resetAnalysisVideo() {
        requirePreviewThread()
        videoSizeKnown = false
        clearAnalysisOverlay()
    }

    override fun onLayout(
        changed: Boolean,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ) {
        super.onLayout(changed, left, top, right, bottom)
        texture?.let { view ->
            transform.setScale(region.columns.toFloat(), region.rows.toFloat())
            transform.postTranslate(region.translateX(view.width), region.translateY(view.height))
            view.setTransform(transform)
        }
        if (zoom.factor != 1f) zoom.applyScale()
        val overlay = analysisOverlay ?: return
        // Both children share this FrameLayout's coordinate space. Preserve letterboxing.
        val bounds = measuredBounds(overlay, surface, lastBounds)
        if (bounds === lastBounds && overlay.width == overlayWidth && overlay.height == overlayHeight) return
        overlayWidth = overlay.width
        overlayHeight = overlay.height
        lastBounds = bounds
        overlay.geometry(
            DetectionOverlayTransform.fromMeasuredBounds(
                overlayWidth,
                overlayHeight,
                bounds,
                analysisRotation,
                analysisMirror,
            ),
        )
    }

    override fun onDetachedFromWindow() {
        clearAnalysisOverlay()
        super.onDetachedFromWindow()
    }
}

private fun requirePreviewThread() = check(Looper.myLooper() === Looper.getMainLooper()) { "Preview UI owner required" }

private fun measuredBounds(
    overlay: LocalPersonOverlay,
    surface: SurfaceView,
    lastBounds: PixelBounds?,
): PixelBounds {
    val x = surface.left - overlay.left
    val y = surface.top - overlay.top
    val endX = surface.right - overlay.left
    val endY = surface.bottom - overlay.top
    return lastBounds?.takeIf { it.left == x && it.top == y && it.right == endX && it.bottom == endY }
        ?: PixelBounds(x, y, endX, endY)
}
