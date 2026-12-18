package myicsee.core

import java.nio.ByteBuffer
import kotlin.random.Random

fun main() {
    val random = Random(741)
    repeat(160) { i ->
        val width = random.nextInt(1, 120)
        val height = random.nextInt(1, 120)
        val t =
            checkNotNull(
                InferenceFrameTransform.create(
                    width,
                    height,
                    (i % 4) * 90,
                    random.nextInt(1, 100),
                    random.nextInt(1, 100),
                ),
            )

        fun plane(
            w: Int,
            h: Int,
            stride: Int,
        ): Yuv420Plane {
            val row = w * stride + 3
            return Yuv420Plane(ByteBuffer.wrap(random.nextBytes(row * h)), row, stride)
        }
        val y = plane(width, height, 1)
        val u = plane((width + 1) / 2, (height + 1) / 2, i % 2 + 1)
        val v = plane((width + 1) / 2, (height + 1) / 2, i % 2 + 1)
        val color = YuvColor.entries[(i / 4) % 4]
        val expected = ByteArray(t.modelWidth * t.modelHeight * 3)
        val actual = ByteArray(expected.size)
        check(ScalarYuvReference.write(t, y, u, v, color, expected, 17))
        check(Yuv420Rgb.write(YuvInput(t, y, u, v, color), actual, 17))
        check(expected.contentEquals(actual)) { "YUV parity case $i" }
    }
    println("160 YUV parity cases passed")
}

// Frozen pre-optimization implementation, test oracle only.
private object ScalarYuvReference {
    fun write(
        transform: InferenceFrameTransform,
        y: Yuv420Plane,
        u: Yuv420Plane,
        v: Yuv420Plane,
        color: YuvColor,
        output: ByteArray,
        padding: Byte = 0,
    ): Boolean {
        val width = transform.sourceWidth
        val height = transform.sourceHeight
        val cw = (width + 1) / 2
        val ch = (height + 1) / 2
        if (output.size != transform.modelWidth * transform.modelHeight * 3 ||
            !y.fits(width, height, output) ||
            !u.fits(cw, ch, output) ||
            !v.fits(cw, ch, output)
        ) {
            return false
        }
        val rw = if (transform.rotation % 180 == 0) width else height
        val rh = if (transform.rotation % 180 == 0) height else width
        output.fill(padding)
        for (dy in 0 until transform.contentHeight) {
            val ry = ((2 * dy + 1) * rh) / (2 * transform.contentHeight)
            for (dx in 0 until transform.contentWidth) {
                val rx = ((2 * dx + 1) * rw) / (2 * transform.contentWidth)
                val sx: Int
                val sy: Int
                when (transform.rotation) {
                    0 -> {
                        sx = rx
                        sy = ry
                    }
                    90 -> {
                        sx = ry
                        sy = height - 1 - rx
                    }
                    180 -> {
                        sx = width - 1 - rx
                        sy = height - 1 - ry
                    }
                    else -> {
                        sx = width - 1 - ry
                        sy = rx
                    }
                }
                val luma = (y.sample(sx, sy) - color.offset) * color.luma
                val cb = u.sample(sx / 2, sy / 2) - 128
                val cr = v.sample(sx / 2, sy / 2) - 128
                val at = ((dy + transform.padTop) * transform.modelWidth + dx + transform.padLeft) * 3
                output[at] = channel(luma + color.redV * cr)
                output[at + 1] = channel(luma + color.greenU * cb + color.greenV * cr)
                output[at + 2] = channel(luma + color.blueU * cb)
            }
        }
        return true
    }

    private fun channel(value: Int): Byte = ((value + 128) shr 8).coerceIn(0, 255).toByte()
}
