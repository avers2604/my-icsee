package myicsee.core

/** Metadata of a borrowed 8-bit decoder plane, measured from its current buffer position. */
data class DecodedPlaneLayout(val rowStride: Int, val pixelStride: Int, val remaining: Int)

/** Full-frame YUV_420_888 only; reject crop/stride ambiguity before touching any pixel. */
object DecodedYuvLayout {
    private const val MAX_BYTES = 32 * 1024 * 1024
    private const val MAX_PIXELS = 8 * 1024 * 1024

    fun accepts(width: Int, height: Int, left: Int, top: Int, right: Int, bottom: Int,
                planes: List<DecodedPlaneLayout>): Boolean {
        if (width !in 1..8192 || height !in 1..8192 || width.toLong() * height > MAX_PIXELS ||
            left != 0 || top != 0 || right != width || bottom != height || planes.size != 3) return false
        val (y, u, v) = planes
        if (y.pixelStride != 1 || u.pixelStride != v.pixelStride || u.rowStride != v.rowStride) return false
        val cw = (width + 1) / 2
        val ch = (height + 1) / 2
        return fits(y, width, height) && fits(u, cw, ch) && fits(v, cw, ch)
    }

    private fun fits(plane: DecodedPlaneLayout, width: Int, height: Int): Boolean {
        if (plane.pixelStride !in 1..2 || plane.rowStride !in 1..MAX_BYTES ||
            plane.remaining !in 1..MAX_BYTES) return false
        val rowBytes = (width - 1L) * plane.pixelStride + 1
        return rowBytes <= plane.rowStride &&
            (height - 1L) * plane.rowStride + rowBytes <= plane.remaining
    }
}
