package myicsee.core

import java.nio.ByteBuffer

fun main() {
    fun plane(
        bytes: ByteArray,
        row: Int,
        pixel: Int = 1,
    ) = Yuv420Plane(ByteBuffer.wrap(bytes), row, pixel)

    fun gray(vararg values: Int) = values.flatMap { listOf(it.toByte(), it.toByte(), it.toByte()) }.toByteArray()
    val y = plane(byteArrayOf(16, 82, 9, 126, 235.toByte(), 9), 3)
    val u = plane(byteArrayOf(128.toByte()), 1)
    val v = plane(byteArrayOf(128.toByte()), 1)
    val expected =
        mapOf(
            0 to gray(0, 77, 128, 255),
            90 to gray(128, 0, 255, 77),
            180 to gray(255, 128, 77, 0),
            270 to gray(77, 255, 0, 128),
        )
    for ((rotation, pixels) in expected) {
        val t = checkNotNull(InferenceFrameTransform.create(2, 2, rotation, 2, 2))
        val output = ByteArray(12)
        check(Yuv420Rgb.write(YuvInput(t, y, u, v, YuvColor.BT601_LIMITED), output))
        check(output.contentEquals(pixels)) { "rotation $rotation: ${output.toList()}" }
    }
    val t = checkNotNull(InferenceFrameTransform.create(2, 2, 0, 2, 2))
    val redY = plane(ByteArray(4) { 81 }, 2)
    val redU = plane(byteArrayOf(90), 1)
    val redV = plane(byteArrayOf(240.toByte()), 1)
    val output = ByteArray(12)
    check(Yuv420Rgb.write(YuvInput(t, redY, redU, redV, YuvColor.BT601_LIMITED), output))
    check(output.map { it.toInt() and 255 }.chunked(3).all { it == listOf(255, 0, 0) })
    check(Yuv420Rgb.write(YuvInput(t, redY, redU, redV, YuvColor.BT709_LIMITED), output))
    check(output.map { it.toInt() and 255 }.chunked(3).all { it == listOf(255, 24, 0) })
    for (color in listOf(YuvColor.BT601_FULL, YuvColor.BT709_FULL)) {
        check(
            Yuv420Rgb.write(YuvInput(t, plane(byteArrayOf(0, 64, 128.toByte(), 255.toByte()), 2), u, v, color), output),
        )
        check(output.contentEquals(gray(0, 64, 128, 255)))
    }
    val wide = checkNotNull(InferenceFrameTransform.create(3, 1, 0, 3, 3))
    val chroma = ByteBuffer.wrap(byteArrayOf(9, 128.toByte(), 128.toByte(), 128.toByte(), 128.toByte(), 9))
    val ub =
        chroma.duplicate().apply {
            position(1)
            limit(5)
        }
    val vb =
        chroma.duplicate().apply {
            position(2)
            limit(5)
        }
    val out = ByteArray(27)
    check(
        Yuv420Rgb.write(
            YuvInput(
                wide,
                plane(byteArrayOf(16, 82, 235.toByte()), 3),
                Yuv420Plane(ub, 4, 2),
                Yuv420Plane(vb, 4, 2),
                YuvColor.BT601_LIMITED,
            ),
            out,
            7,
        ),
    )
    check(out.contentEquals(ByteArray(9) { 7 } + gray(0, 77, 255) + ByteArray(9) { 7 }))
    check(ub.position() == 1 && ub.limit() == 5 && vb.position() == 2 && vb.limit() == 5)
    val odd = checkNotNull(InferenceFrameTransform.create(3, 3, 0, 1, 1))
    check(
        Yuv420Rgb.write(
            YuvInput(
                odd,
                plane(
                    ByteArray(9) {
                        235.toByte()
                    },
                    3,
                ),
                plane(
                    ByteArray(4) {
                        128.toByte()
                    },
                    2,
                ),
                plane(ByteArray(4) { 128.toByte() }, 2),
                YuvColor.BT601_LIMITED,
            ),
            ByteArray(3),
        ),
    )
    val sentinel = ByteArray(12) { 42 }
    for (bad in listOf(
        plane(byteArrayOf(1, 2, 3), 2),
        plane(ByteArray(4), 1),
        plane(ByteArray(4), Int.MAX_VALUE),
        plane(ByteArray(4), 2, 3),
    )) {
        check(!Yuv420Rgb.write(YuvInput(t, bad, u, v, YuvColor.BT601_LIMITED), sentinel))
        check(sentinel.all { it == 42.toByte() })
    }
    check(!Yuv420Rgb.write(YuvInput(t, y, u, v, YuvColor.BT601_LIMITED), ByteArray(11)))
    check(!Yuv420Rgb.write(YuvInput(t, plane(sentinel, 2), u, v, YuvColor.BT601_LIMITED), sentinel))
    check(sentinel.all { it == 42.toByte() })
    println("YUV420 model RGB fixtures passed")
}
