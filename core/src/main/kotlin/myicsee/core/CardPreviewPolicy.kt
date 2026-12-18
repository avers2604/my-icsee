package myicsee.core

private const val MAX_SOURCE_EDGE = 8192

/** Small in-memory stills; reject invalid dimensions and unknown lenses. */
object CardPreviewPolicy {
    const val MAX_EDGE = 480
    const val TIMEOUT_MS = 15000L

    @JvmStatic fun size(
        width: Int,
        height: Int,
    ): Pair<Int, Int>? {
        if (width !in 1..MAX_SOURCE_EDGE || height !in 1..MAX_SOURCE_EDGE) return null
        val edge = maxOf(width, height)
        if (edge <= MAX_EDGE) return width to height
        return maxOf(1, width * MAX_EDGE / edge) to maxOf(1, height * MAX_EDGE / edge)
    }

    @JvmStatic fun validLens(
        lens: Int,
        dual: Boolean,
    ): Boolean = lens == 0 || lens == 1 && dual
}
