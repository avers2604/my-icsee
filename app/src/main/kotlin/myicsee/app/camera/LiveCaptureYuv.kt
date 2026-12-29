package myicsee.app.camera

import android.graphics.Bitmap
import android.media.Image
import java.nio.ByteBuffer

private const val COLOR_MAX = 255
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8

/** Plane offsets and pixel strides can differ, including interleaved chroma on vendor encoders. */
internal class CapturePlane(
    buffer: ByteBuffer,
    private val rowStride: Int,
    private val pixelStride: Int,
) {
    private val bytes = buffer.duplicate()
    private val base = bytes.position()

    fun write(
        index: Int,
        row: ByteArray,
    ) {
        val offset = base + index * rowStride
        if (pixelStride == 1) {
            bytes.position(offset)
            bytes.put(row)
        } else {
            for (p in row.indices) bytes.put(offset + p * pixelStride, row[p])
        }
    }
}

/** BT.601 limited-range YUV 4:2:0. All large buffers are allocated once per clip. */
internal class LiveCaptureYuv(
    private val size: LiveCaptureSize,
) {
    private val colors = IntArray(size.pixels)
    private val y = ByteArray(size.width)
    private val u = ByteArray(size.width / 2)
    private val v = ByteArray(size.width / 2)

    fun write(
        bitmap: Bitmap,
        image: Image,
    ) {
        check(image.width == size.width && image.height == size.height)
        bitmap.getPixels(colors, 0, size.width, 0, 0, size.width, size.height)
        val planes = image.planes.map { CapturePlane(it.buffer, it.rowStride, it.pixelStride) }
        convert(colors, planes[0], planes[1], planes[2])
    }

    fun convert(
        rgb: IntArray,
        luminance: CapturePlane,
        blue: CapturePlane,
        red: CapturePlane,
    ) {
        for (row in 0 until size.height) {
            val start = row * size.width
            for (x in y.indices) {
                val color = rgb[start + x]
                y[x] = luma(color)
            }
            luminance.write(row, y)
            if (row % 2 == 0) {
                chroma(rgb, start)
                blue.write(row / 2, u)
                red.write(row / 2, v)
            }
        }
    }

    @Suppress("MagicNumber") // Integer BT.601 coefficients and round-to-nearest offsets.
    private fun luma(color: Int): Byte {
        val r = color ushr RED_SHIFT and COLOR_MAX
        val g = color ushr GREEN_SHIFT and COLOR_MAX
        val b = color and COLOR_MAX
        return (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte()
    }

    @Suppress("MagicNumber") // Average each 2x2 group in the same fixed-point transform.
    private fun chroma(
        rgb: IntArray,
        start: Int,
    ) {
        for (x in u.indices) {
            val offset = start + x * 2
            val top = pair(rgb, offset)
            val bottom = pair(rgb, offset + size.width)
            val sum = top + bottom
            val r = (sum ushr 20) and 1023
            val g = (sum ushr 10) and 1023
            val b = sum and 1023
            u[x] = (((-38 * r - 74 * g + 112 * b + 512) shr 10) + 128).toByte()
            v[x] = (((112 * r - 94 * g - 18 * b + 512) shr 10) + 128).toByte()
        }
    }

    private fun pair(
        rgb: IntArray,
        offset: Int,
    ) = packed(rgb[offset]) + packed(rgb[offset + 1])

    @Suppress("MagicNumber") // Give each channel 10 bits for four 8-bit values without carry.
    private fun packed(color: Int) =
        ((color and 0xff0000) shl 4) or ((color and 0xff00) shl 2) or (color and 0xff)
}
