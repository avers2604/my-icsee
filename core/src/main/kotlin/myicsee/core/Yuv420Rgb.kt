package myicsee.core

import java.nio.ByteBuffer

/** Borrowed, sliced plane; source owner keeps its frame alive and immutable until write returns. */
class Yuv420Plane(buffer: ByteBuffer, private val rowStride: Int, private val pixelStride: Int) {
    private val bytes = buffer.slice().asReadOnlyBuffer()
    private val backing = if (buffer.hasArray()) buffer.array() else null

    internal fun fits(width: Int, height: Int, output: ByteArray): Boolean {
        if (width <= 0 || height <= 0 || backing === output || pixelStride !in 1..2 ||
            rowStride !in 1..MAX_BYTES || bytes.remaining() > MAX_BYTES) return false
        val rowBytes = (width - 1L) * pixelStride + 1
        return rowBytes <= rowStride && (height - 1L) * rowStride + rowBytes <= bytes.remaining()
    }

    internal fun sample(x: Int, y: Int): Int = bytes.get(y * rowStride + x * pixelStride).toInt() and 255

    private companion object { const val MAX_BYTES = 32 * 1024 * 1024 }
}

/** Explicit approximate integer YCbCr conversion matrices; never infer color range from frame size. */
enum class YuvColor(
    internal val offset: Int, internal val luma: Int, internal val redV: Int,
    internal val greenU: Int, internal val greenV: Int, internal val blueU: Int
) {
    BT601_LIMITED(16, 298, 409, -100, -208, 516),
    BT709_LIMITED(16, 298, 459, -55, -136, 541),
    BT601_FULL(0, 256, 359, -88, -183, 454),
    BT709_FULL(0, 256, 403, -48, -120, 475)
}

/** Full uncropped 8-bit YUV420 only. Nearest-neighbor sampling directly into model RGB888.
 * Output must be disjoint from all plane storage, including opaque/read-only buffer backing.
 * No image acquisition, ownership transfer, or secure surface access. Invalid input leaves output intact.
 */
object Yuv420Rgb {
    fun write(
        transform: InferenceFrameTransform, y: Yuv420Plane, u: Yuv420Plane, v: Yuv420Plane,
        color: YuvColor, output: ByteArray, padding: Byte = 0
    ): Boolean {
        val width = transform.sourceWidth
        val height = transform.sourceHeight
        val cw = (width + 1) / 2
        val ch = (height + 1) / 2
        if (output.size != transform.modelWidth * transform.modelHeight * 3 ||
            !y.fits(width, height, output) || !u.fits(cw, ch, output) || !v.fits(cw, ch, output)) return false
        val rw = if (transform.rotation % 180 == 0) width else height
        val rh = if (transform.rotation % 180 == 0) height else width
        // Each output column uses the same source coordinate in every row.
        val columns = IntArray(transform.contentWidth) { x -> ((2 * x + 1) * rw) / (2 * transform.contentWidth) }
        output.fill(padding)
        for (dy in 0 until transform.contentHeight) {
            val ry = ((2 * dy + 1) * rh) / (2 * transform.contentHeight)
            var at = ((dy + transform.padTop) * transform.modelWidth + transform.padLeft) * 3
            for (rx in columns) {
                val sx: Int
                val sy: Int
                when (transform.rotation) {
                    0 -> { sx = rx; sy = ry }
                    90 -> { sx = ry; sy = height - 1 - rx }
                    180 -> { sx = width - 1 - rx; sy = height - 1 - ry }
                    else -> { sx = width - 1 - ry; sy = rx }
                }
                val luma = (y.sample(sx, sy) - color.offset) * color.luma
                val cb = u.sample(sx / 2, sy / 2) - 128
                val cr = v.sample(sx / 2, sy / 2) - 128
                output[at] = channel(luma + color.redV * cr)
                output[at + 1] = channel(luma + color.greenU * cb + color.greenV * cr)
                output[at + 2] = channel(luma + color.blueU * cb)
                at += 3
            }
        }
        return true
    }

    private fun channel(value: Int): Byte = ((value + 128) shr 8).coerceIn(0, 255).toByte()
}
