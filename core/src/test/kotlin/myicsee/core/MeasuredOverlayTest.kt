package myicsee.core

fun main() {
    val full = NormalizedBox(0f, 0f, 1f, 1f)

    fun map(
        w: Int,
        h: Int,
        l: Int,
        t: Int,
        r: Int,
        b: Int,
        rotation: Int = 0,
        mirror: Boolean = false,
    ) = DetectionOverlayTransform.fromMeasuredBounds(w, h, PixelBounds(l, t, r, b), rotation, mirror)
    val wide = checkNotNull(map(160, 120, 0, 15, 160, 105))
    check(wide.toView(full) == NormalizedBox(0f, .125f, 1f, .875f))
    val tall = checkNotNull(map(160, 120, 40, 0, 120, 120, 90, true))
    check(tall.toView(full) == NormalizedBox(.25f, 0f, .75f, 1f))
    val source = NormalizedBox(.25f, .125f, .5f, .625f)
    check(tall.toSource(checkNotNull(tall.toView(source))) == source)
    check(tall.toSource(NormalizedBox(0f, 0f, .5f, .5f)) == null)
    for (bad in listOf(
        map(0, 120, 0, 0, 1, 1),
        map(160, 0, 0, 0, 1, 1),
        map(160, 120, -1, 0, 160, 120),
        map(160, 120, 0, 0, 161, 120),
        map(160, 120, 0, 0, 160, 121),
        map(160, 120, 1, 1, 1, 2),
        map(160, 120, 0, 5, 160, 4),
        map(160, 120, 0, 0, 160, 120, 45),
        map(Int.MAX_VALUE, 120, Int.MAX_VALUE - 1, 0, Int.MAX_VALUE, 120),
    )) {
        check(bad == null)
    }
    println("Measured overlay bounds fixtures passed")
}
