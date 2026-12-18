package myicsee.app.camera

import android.graphics.ImageFormat
import android.media.Image
import android.media.MediaFormat
import myicsee.core.DecodedPlaneLayout
import myicsee.core.DecodedYuvLayout
import myicsee.core.DecoderTarget
import myicsee.core.FrameReceipt
import myicsee.core.InferenceFrameTransform
import myicsee.core.LocalYuvInference
import myicsee.core.LocalYuvWorker
import myicsee.core.PersonObservation
import myicsee.core.PixelBounds
import myicsee.core.Yuv420Plane
import myicsee.core.YuvColor
import myicsee.core.YuvInput

private const val YUV_PLANES = 3

/** Borrowed synchronous decoder image bridge. The caller owns Image.close and the codec buffer.
 * Never retain this object after the image is closed or releaseOutputBuffer is called.
 * Capture time is supplied by the owner from a verified monotonic frame clock, not Image.timestamp.
 * Not a surface readback path and not connected to either production player.
 */
internal class DecoderYuvFrame private constructor(
    private val input: YuvInput,
) {
    fun process(
        inference: LocalYuvInference,
        epoch: Long,
        capturedMs: Long,
    ): PersonObservation? = inference.process(epoch, capturedMs, input)

    /** Copies model RGB before returning; the decoder may release Image immediately. */
    fun submit(
        worker: LocalYuvWorker,
        epoch: Long,
        capturedMs: Long,
    ): Boolean = worker.submit(epoch, capturedMs, input)

    companion object {
        /** Receipt must already be matched by the decoder ledger. Null or unsupported image
         * invalidates older observations; ordinary busy drops do not invalidate them.
         * The caller still owns Image.close and the codec output buffer.
         */
        fun submitOrReject(
            worker: LocalYuvWorker,
            receipt: FrameReceipt,
            image: Image?,
            format: MediaFormat?,
            target: DecoderTarget,
        ): Boolean {
            val epoch = receipt.epoch
            val receivedMs = receipt.receivedMs
            val frame =
                if (image != null && format != null) {
                    borrow(image, format, target.rotation, target.size.width, target.size.height)
                } else {
                    null
                }
            if (frame == null) {
                worker.rejectFrame(epoch, receivedMs)
                return false
            }
            return frame.submit(worker, epoch, receivedMs)
        }

        fun borrow(
            image: Image,
            format: MediaFormat,
            rotation: Int,
            modelWidth: Int,
            modelHeight: Int,
        ): DecoderYuvFrame? =
            try {
                readImage(image, format, rotation, modelWidth, modelHeight)
            } catch (_: RuntimeException) {
                // Invalidated image, unavailable metadata or unsupported vendor buffer.
                null
            }

        private fun readImage(
            image: Image,
            format: MediaFormat,
            rotation: Int,
            modelWidth: Int,
            modelHeight: Int,
        ): DecoderYuvFrame? {
            if (image.format != ImageFormat.YUV_420_888) return null
            val color = colorOf(format) ?: return null
            val transform =
                InferenceFrameTransform.create(
                    image.width,
                    image.height,
                    rotation,
                    modelWidth,
                    modelHeight,
                ) ?: return null
            return copyViews(image, transform, color)
        }

        private fun colorOf(format: MediaFormat): YuvColor? {
// Missing or HDR color metadata is unsupported rather than guessed.
            if (!format.containsKey(MediaFormat.KEY_COLOR_STANDARD) ||
                !format.containsKey(MediaFormat.KEY_COLOR_RANGE) ||
                !format.containsKey(MediaFormat.KEY_COLOR_TRANSFER)
            ) {
                return null
            }
            return decoderYuvColor(
                format.getInteger(MediaFormat.KEY_COLOR_STANDARD),
                format.getInteger(MediaFormat.KEY_COLOR_RANGE),
                format.getInteger(MediaFormat.KEY_COLOR_TRANSFER),
            )
        }

        private fun copyViews(
            image: Image,
            transform: InferenceFrameTransform,
            color: YuvColor,
        ): DecoderYuvFrame? {
            val width = image.width
            val height = image.height
            val crop = image.cropRect
            val planes = image.planes
            if (planes.size != YUV_PLANES) return null
            val buffers = planes.map { it.buffer.slice() }
            val layouts =
                planes.mapIndexed { i, plane ->
                    DecodedPlaneLayout(plane.rowStride, plane.pixelStride, buffers[i].remaining())
                }
            val bounds = PixelBounds(crop.left, crop.top, crop.right, crop.bottom)
            return if (DecodedYuvLayout.accepts(width, height, bounds, layouts)) {
                val borrowed =
                    layouts.mapIndexed { i, layout ->
                        Yuv420Plane(buffers[i], layout.rowStride, layout.pixelStride)
                    }
                DecoderYuvFrame(YuvInput(transform, borrowed[0], borrowed[1], borrowed[2], color))
            } else {
                null
            }
        }
    }
}

internal fun decoderYuvColor(
    standard: Int,
    range: Int,
    transfer: Int,
): YuvColor? {
    if (transfer != MediaFormat.COLOR_TRANSFER_SDR_VIDEO) return null
    val full =
        when (range) {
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
