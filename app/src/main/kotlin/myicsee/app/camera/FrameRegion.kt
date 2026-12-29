package myicsee.app.camera

/** A crop of one decoded frame. A screen position never identifies an ONVIF profile or XM motor. */
internal enum class FrameRegion(
    val columns: Int,
    val rows: Int,
) {
    FULL(1, 1),
    STACK(1, 1),
    PAIR(1, 1),
    TOP(1, 2),
    BOTTOM(1, 2),
    LEFT(2, 1),
    RIGHT(2, 1),
    ;

    val split get() = this != FULL
    val cropped get() = columns == 2 || rows == 2
    val stacked get() = rows == 2 || this == STACK

    fun both(): FrameRegion =
        when {
            !split -> FULL
            stacked -> STACK
            else -> PAIR
        }

    fun aspect(source: Double): Double = source * rows / columns

    fun translateX(width: Int): Float = if (this == RIGHT) -width.toFloat() else 0f

    fun translateY(height: Int): Float = if (this == BOTTOM) -height.toFloat() else 0f

    fun half(second: Boolean): FrameRegion =
        when {
            !split -> FULL
            stacked -> if (second) BOTTOM else TOP
            else -> if (second) RIGHT else LEFT
        }

    companion object {
        fun restore(saved: String?): FrameRegion = entries.find { it.name == saved } ?: FULL
    }
}
