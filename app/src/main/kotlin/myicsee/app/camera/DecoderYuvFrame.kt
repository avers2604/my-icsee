package myicsee.app.camera

import android.graphics.ImageFormat
import android.media.Image
import android.media.MediaFormat
import myicsee.core.DecodedPlaneLayout
import myicsee.core.DecodedYuvLayout
import myicsee.core.InferenceFrameTransform
import myicsee.core.LocalYuvInference
import myicsee.core.LocalYuvWorker
import myicsee.core.PersonObservation
import myicsee.core.Yuv420Plane
import myicsee.core.YuvColor

/** Borrowed synchronous decoder image bridge. The caller owns Image.close and the codec buffer.
 * Never retain this object after the image is closed or releaseOutputBuffer is called.
 * Capture time is supplied by the owner from a verified monotonic frame clock, not Image.timestamp.
 * Not a surface readback path and not connected to either production player.
 */
internal class DecoderYuvFrame private constructor(
    private val transform: InferenceFrameTransform,
    private val y: Yuv420Plane,
    private val u: Yuv420Plane,
    private val v: Yuv420Plane,
    private val color: YuvColor
) {
    fun process(inference: LocalYuvInference, epoch: Long, capturedMs: Long): PersonObservation? =
        inference.process(epoch, capturedMs, transform, y, u, v, color)

    /** Copies model RGB before returning; the decoder may release Image immediately. */
    fun submit(worker: LocalYuvWorker, epoch: Long, capturedMs: Long): Boolean =
        worker.submit(epoch, capturedMs, transform, y, u, v, color)

    companion object {
        /** Receipt must already be matched by the decoder ledger. Null or unsupported image
         * invalidates older observations; ordinary busy drops do not invalidate them.
         * The caller still owns Image.close and the codec output buffer.
         */
        fun submitOrReject(worker: LocalYuvWorker, epoch: Long, receivedMs: Long,
                           image: Image?, format: MediaFormat?, rotation: Int,
                           modelWidth: Int, modelHeight: Int): Boolean {
            val frame = if (image != null && format != null) {
                borrow(image, format, rotation, modelWidth, modelHeight)
            } else null
            if (frame == null) {
                worker.rejectFrame(epoch, receivedMs)
                return false
            }
            return frame.submit(worker, epoch, receivedMs)
        }

        fun borrow(image: Image, format: MediaFormat, rotation: Int, modelWidth: Int,
                   modelHeight: Int): DecoderYuvFrame? {
            return try {
                if (image.format != ImageFormat.YUV_420_888) return null
                val width = image.width
                val height = image.height
                val crop = image.cropRect
                val planes = image.planes
                if (planes.size != 3) return null
                val buffers = planes.map { it.buffer.slice() }
                val layouts = planes.mapIndexed { i, plane ->
                    DecodedPlaneLayout(plane.rowStride, plane.pixelStride, buffers[i].remaining())
                }
                if (!DecodedYuvLayout.accepts(width, height, crop.left, crop.top, crop.right, crop.bottom, layouts)) return null
                // Missing or HDR color metadata is unsupported rather than guessed.
                if (!format.containsKey(MediaFormat.KEY_COLOR_STANDARD) ||
                    !format.containsKey(MediaFormat.KEY_COLOR_RANGE) ||
                    !format.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) return null
                val color = decoderYuvColor(format.getInteger(MediaFormat.KEY_COLOR_STANDARD),
                    format.getInteger(MediaFormat.KEY_COLOR_RANGE),
                    format.getInteger(MediaFormat.KEY_COLOR_TRANSFER)) ?: return null
                val transform = InferenceFrameTransform.create(width, height, rotation, modelWidth, modelHeight) ?: return null
                val borrowed = layouts.mapIndexed { i, layout ->
                    Yuv420Plane(buffers[i], layout.rowStride, layout.pixelStride)
                }
                DecoderYuvFrame(transform, borrowed[0], borrowed[1], borrowed[2], color)
            } catch (_: RuntimeException) {
                // Invalidated image, unavailable metadata or unsupported vendor buffer.
                null
            }
        }
    }
}

internal fun decoderYuvColor(standard: Int, range: Int, transfer: Int): YuvColor? {
    if (transfer != MediaFormat.COLOR_TRANSFER_SDR_VIDEO) return null
    val full = when (range) {
        MediaFormat.COLOR_RANGE_FULL -> true
        MediaFormat.COLOR_RANGE_LIMITED -> false
        else -> return null
    }
    return when (standard) {
        MediaFormat.COLOR_STANDARD_BT601_PAL, MediaFormat.COLOR_STANDARD_BT601_NTSC ->
            if (full) YuvColor.BT601_FULL else YuvColor.BT601_LIMITED
        MediaFormat.COLOR_STANDARD_BT709 ->
            if (full) YuvColor.BT709_FULL else YuvColor.BT709_LIMITED
        else -> null
    }
}
