package myicsee.app.camera

/** A gesture region is only a touch boundary, never a camera or motor channel number. */
internal enum class PtzRegion {
    FULL, TOP, BOTTOM, LEFT, RIGHT, OFF;

    fun contains(x: Float, y: Float, width: Int, height: Int): Boolean {
        if (x !in 0f..<width.toFloat() || y !in 0f..<height.toFloat()) return false
        return when (this) {
            FULL -> true
            TOP -> y < height / 2f
            BOTTOM -> y >= height / 2f
            LEFT -> x < width / 2f
            RIGHT -> x >= width / 2f
            OFF -> false
        }
    }
}

/**
 * Use three distinct speed bands at most. A little hysteresis prevents repeated Stop/Start
 * exchanges when the finger hovers near a boundary. Never exceed the user-selected limit.
 */
internal object PtzDrag {
    private const val MID_DP = 52
    private const val FAR_DP = 88
    private const val MARGIN_DP = 8

    fun rate(displacementDp: Float, limit: Int, previous: Int): Int {
        val high = limit.coerceIn(1, 8)
        val middle = if (high <= 2) high else (high + 1) / 2
        val far = if (previous == high) FAR_DP - MARGIN_DP else FAR_DP
        val mid = if (previous >= middle) MID_DP - MARGIN_DP else MID_DP
        return when {
            displacementDp >= far -> high
            displacementDp >= mid -> middle
            else -> 1
        }
    }
}
