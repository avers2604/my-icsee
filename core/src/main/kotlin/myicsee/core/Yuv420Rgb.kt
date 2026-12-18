package myicsee.core

import java.nio.ByteBuffer

private const val BT601_BLUE = 516
private const val BT601_RED = 409
private const val BT601_U = 100
private const val BT601_V = 208
private const val BT709_BLUE = 541
private const val BT709_RED = 459
private const val BT709_U = 55
private const val BT709_V = 136
private const val BYTE_MASK = 255
private const val CHROMA_CENTER = 128
private const val FRACTION_BITS = 8
private const val FULL601_BLUE = 454
private const val FULL601_RED = 359
private const val FULL601_U = 88
private const val FULL601_V = 183
private const val FULL709_BLUE = 475
private const val FULL709_RED = 403
private const val FULL709_U = 48
private const val FULL709_V = 120
private const val FULL_LUMA = 256
private const val HALF_TURN = 180
private const val LIMITED_BLACK = 16
private const val LIMITED_LUMA = 298
private const val QUARTER_TURN = 90
private const val RGB_CHANNELS = 3
private const val ROUNDING_BIAS = 128

/** Borrowed, sliced plane; source owner keeps its frame alive and immutable until write returns. */
class Yuv420Plane(
    buffer: ByteBuffer,
    private val rowStride: Int,
    private val pixelStride: Int,
) {
    private val bytes = buffer.slice().asReadOnlyBuffer()
    private val backing = if (buffer.hasArray()) buffer.array() else null

    internal fun fits(
        width: Int,
        height: Int,
        output: ByteArray,
    ): Boolean {
        if (width <= 0 || height <= 0 || backing === output) return false
        if (
            pixelStride !in 1..2 ||
            rowStride !in 1..MAX_BYTES ||
            bytes.remaining() > MAX_BYTES
        ) {
            return false
        }
        val rowBytes = (width - 1L) * pixelStride + 1
        return rowBytes <= rowStride && (height - 1L) * rowStride + rowBytes <= bytes.remaining()
    }

    internal fun sample(
        x: Int,
        y: Int,
    ): Int = bytes.get(y * rowStride + x * pixelStride).toInt() and BYTE_MASK

    private companion object {
        const val MAX_BYTES = 32 * 1024 * 1024
    }
}

/** Explicit approximate integer YCbCr conversion matrices; never infer color range from frame size. */
enum class YuvColor(
    internal val offset: Int,
    internal val luma: Int,
    internal val redV: Int,
    internal val greenU: Int,
    internal val greenV: Int,
    internal val blueU: Int,
) {
    BT601_LIMITED(LIMITED_BLACK, LIMITED_LUMA, BT601_RED, -BT601_U, -BT601_V, BT601_BLUE),
    BT709_LIMITED(LIMITED_BLACK, LIMITED_LUMA, BT709_RED, -BT709_U, -BT709_V, BT709_BLUE),
    BT601_FULL(0, FULL_LUMA, FULL601_RED, -FULL601_U, -FULL601_V, FULL601_BLUE),
    BT709_FULL(0, FULL_LUMA, FULL709_RED, -FULL709_U, -FULL709_V, FULL709_BLUE),
}

/** Full uncropped 8-bit YUV420 only. Nearest-neighbor sampling directly into model RGB888.
 * Output must be disjoint from all plane storage, including opaque/read-only buffer backing.
 * No image acquisition, ownership transfer, or secure surface access. Invalid input leaves output intact.
 */
object Yuv420Rgb {
    fun write(
        input: YuvInput,
        output: ByteArray,
        padding: Byte = 0,
    ): Boolean {
        if (output.size != input.transform.modelWidth * input.transform.modelHeight * RGB_CHANNELS) return false
        val transform = input.transform
        val y = input.y
        val u = input.u
        val v = input.v
        val color = input.color
        val width = transform.sourceWidth
        val height = transform.sourceHeight
        val cw = (width + 1) / 2
        val ch = (height + 1) / 2
        if (
            !y.fits(width, height, output) ||
            !u.fits(cw, ch, output) ||
            !v.fits(cw, ch, output)
        ) {
            return false
        }
        val rw = if (transform.rotation % HALF_TURN == 0) width else height
        val rh = if (transform.rotation % HALF_TURN == 0) height else width
        // Each output column uses the same source coordinate in every row.
        val columns = IntArray(transform.contentWidth) { x -> ((2 * x + 1) * rw) / (2 * transform.contentWidth) }
        output.fill(padding)
        for (dy in 0 until transform.contentHeight) {
            val ry = ((2 * dy + 1) * rh) / (2 * transform.contentHeight)
            var at = ((dy + transform.padTop) * transform.modelWidth + transform.padLeft) * RGB_CHANNELS
            for (rx in columns) {
                val sx: Int
                val sy: Int
                when (transform.rotation) {
                    0 -> {
                        sx = rx
                        sy = ry
                    }
                    QUARTER_TURN -> {
                        sx = ry
                        sy = height - 1 - rx
                    }
                    HALF_TURN -> {
                        sx = width - 1 - rx
                        sy = height - 1 - ry
                    }
                    else -> {
                        sx = width - 1 - ry
                        sy = rx
                    }
                }
                val luma = (y.sample(sx, sy) - color.offset) * color.luma
                val cb = u.sample(sx / 2, sy / 2) - CHROMA_CENTER
                val cr = v.sample(sx / 2, sy / 2) - CHROMA_CENTER
                output[at] = channel(luma + color.redV * cr)
                output[at + 1] = channel(luma + color.greenU * cb + color.greenV * cr)
                output[at + 2] = channel(luma + color.blueU * cb)
                at += RGB_CHANNELS
            }
        }
        return true
    }

    private fun channel(value: Int): Byte = ((value + ROUNDING_BIAS) shr FRACTION_BITS).coerceIn(0, BYTE_MASK).toByte()
}
