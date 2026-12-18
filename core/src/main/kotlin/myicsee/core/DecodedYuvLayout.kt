package myicsee.core

private const val MAX_EDGE = 8192
private const val YUV_PLANES = 3

/** Metadata of a borrowed 8-bit decoder plane, measured from its current buffer position. */
data class DecodedPlaneLayout(
    val rowStride: Int,
    val pixelStride: Int,
    val remaining: Int,
)

/** Full-frame YUV_420_888 only; reject crop/stride ambiguity before touching any pixel. */
object DecodedYuvLayout {
    private const val MAX_BYTES = 32 * 1024 * 1024
    private const val MAX_PIXELS = 8 * 1024 * 1024

    fun accepts(
        width: Int,
        height: Int,
        crop: PixelBounds,
        planes: List<DecodedPlaneLayout>,
    ): Boolean {
        val invalidSize = width !in 1..MAX_EDGE || height !in 1..MAX_EDGE || width.toLong() * height > MAX_PIXELS
        val invalidOrigin = crop.left != 0 || crop.top != 0
        val cropped = crop.right != width || crop.bottom != height || planes.size != YUV_PLANES
        if (invalidSize || invalidOrigin || cropped) {
            return false
        }
        return validPlanes(width, height, planes)
    }

    private fun validPlanes(
        width: Int,
        height: Int,
        planes: List<DecodedPlaneLayout>,
    ): Boolean {
        val (y, u, v) = planes
        if (y.pixelStride != 1 || u.pixelStride != v.pixelStride || u.rowStride != v.rowStride) return false
        val cw = (width + 1) / 2
        val ch = (height + 1) / 2
        return fits(y, width, height) && fits(u, cw, ch) && fits(v, cw, ch)
    }

    private fun fits(
        plane: DecodedPlaneLayout,
        width: Int,
        height: Int,
    ): Boolean {
        if (plane.pixelStride !in 1..2 ||
            plane.rowStride !in 1..MAX_BYTES ||
            plane.remaining !in 1..MAX_BYTES
        ) {
            return false
        }
        val rowBytes = (width - 1L) * plane.pixelStride + 1
        return rowBytes <= plane.rowStride &&
            (height - 1L) * plane.rowStride + rowBytes <= plane.remaining
    }
}
