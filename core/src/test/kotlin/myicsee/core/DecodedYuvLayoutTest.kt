package myicsee.core

fun main() {
    val y = DecodedPlaneLayout(640, 1, 640 * 480)
    val u = DecodedPlaneLayout(640, 2, 640 * 239 + 639)
    val v = u

    fun valid(
        width: Int = 640,
        height: Int = 480,
        left: Int = 0,
        top: Int = 0,
        right: Int = width,
        bottom: Int = height,
        planes: List<DecodedPlaneLayout> = listOf(y, u, v),
    ) = DecodedYuvLayout.accepts(width, height, PixelBounds(left, top, right, bottom), planes)
    check(valid())
    check(valid(planes = listOf(y, DecodedPlaneLayout(320, 1, 320 * 240), DecodedPlaneLayout(320, 1, 320 * 240))))
    check(
        valid(
            3,
            3,
            planes = listOf(DecodedPlaneLayout(3, 1, 9), DecodedPlaneLayout(2, 1, 4), DecodedPlaneLayout(2, 1, 4)),
        ),
    )
    check(!valid(left = 1))
    check(!valid(top = 1))
    check(!valid(right = 639))
    check(!valid(bottom = 479))
    check(!valid(width = 0))
    check(!valid(width = Int.MAX_VALUE))
    check(!valid(width = 8192, height = 8192))
    check(!valid(planes = listOf(y, u)))
    check(!valid(planes = listOf(y.copy(pixelStride = 2), u, v)))
    check(!valid(planes = listOf(y, u.copy(pixelStride = 3), v.copy(pixelStride = 3))))
    check(!valid(planes = listOf(y, u.copy(rowStride = 641), v)))
    check(!valid(planes = listOf(y, u, v.copy(pixelStride = 1))))
    check(!valid(planes = listOf(y.copy(remaining = y.remaining - 1), u, v)))
    check(!valid(planes = listOf(y, u.copy(remaining = u.remaining - 1), v)))
    check(!valid(planes = listOf(y.copy(rowStride = 639), u, v)))
    check(!valid(planes = listOf(y.copy(remaining = Int.MAX_VALUE), u, v)))
    check(!valid(planes = listOf(y.copy(rowStride = Int.MAX_VALUE), u, v)))
    println("Decoded YUV layout fixtures passed")
}
