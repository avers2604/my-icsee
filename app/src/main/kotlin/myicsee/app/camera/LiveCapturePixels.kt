package myicsee.app.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Handler
import android.view.PixelCopy
import android.view.Surface
import android.view.TextureView
import kotlin.math.roundToInt

private const val PHOTO_EDGE = 1600
private const val VIDEO_EDGE = 960
private const val MACROBLOCK = 16
private const val MIN_VIDEO_EDGE = 96

internal data class LiveCaptureSize(
    val width: Int,
    val height: Int,
) {
    val pixels get() = width * height

    companion object {
        fun fit(
            width: Int,
            height: Int,
            video: Boolean,
        ): LiveCaptureSize? {
            if (width <= 0 || height <= 0) return null
            val limit = if (video) VIDEO_EDGE else PHOTO_EDGE
            val scale = minOf(1.0, limit.toDouble() / maxOf(width, height))
            val alignment = if (video) MACROBLOCK else 1

            fun edge(value: Int) = (value * scale / alignment).roundToInt() * alignment
            val result = LiveCaptureSize(edge(width), edge(height))
            val minimum = if (video) MIN_VIDEO_EDGE else 1
            return result.takeIf { minOf(it.width, it.height) >= minimum }
        }
    }
}

/**
 * Copy only the video producer. Never copy the app window, credentials, controls or a neighbouring tile.
 * A TextureView transform is a display effect, so crop its raw producer explicitly to the requested half.
 * A single session owns one reusable bitmap and allows only one copy or encode in flight.
 */
internal class LiveCapturePixels(
    private val frame: CameraVideoFrame,
    val size: LiveCaptureSize,
) {
    private val output = frame.videoOutput
    private val region = frame.region
    private val sourceWidth = size.width * region.columns
    private val sourceHeight = size.height * region.rows
    private val raw = Bitmap.createBitmap(sourceWidth, sourceHeight, Bitmap.Config.ARGB_8888)
    private val cropped =
        if (region.cropped) Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888) else null
    private val canvas = cropped?.let { Canvas(it) }
    private val crop = sourceRect(region, size)

    private fun valid() = output.isShown && output === frame.videoOutput && frame.region == region

    fun copy(
        main: Handler,
        done: (Bitmap?) -> Unit,
    ) {
        if (!valid()) {
            done(null)
            return
        }
        var owned: Surface? = null
        val started =
            runCatching {
                val source =
                    if (output is TextureView) {
                        Surface(checkNotNull(output.surfaceTexture)).also { owned = it }
                    } else {
                        frame.surface.holder.surface
                    }
                check(source.isValid)
                PixelCopy.request(source, raw, { status ->
                    owned?.release()
                    val ready = status == PixelCopy.SUCCESS && valid()
                    done(if (ready) selectedFrame() else null)
                }, main)
            }
        if (started.isFailure) {
            owned?.release()
            done(null)
        }
    }

    private fun selectedFrame(): Bitmap {
        canvas?.drawBitmap(raw, crop, Rect(0, 0, size.width, size.height), null)
        return cropped ?: raw
    }

    companion object {
        fun create(
            frame: CameraVideoFrame,
            video: Boolean,
        ): LiveCapturePixels? {
            val view = frame.videoOutput
            val size = LiveCaptureSize.fit(view.width, view.height, video) ?: return null
            return if (view.isShown) runCatching { LiveCapturePixels(frame, size) }.getOrNull() else null
        }

        fun sourceRect(
            region: FrameRegion,
            size: LiveCaptureSize,
        ): Rect {
            val left = if (region == FrameRegion.RIGHT) size.width else 0
            val top = if (region == FrameRegion.BOTTOM) size.height else 0
            return Rect(left, top, left + size.width, top + size.height)
        }
    }
}
