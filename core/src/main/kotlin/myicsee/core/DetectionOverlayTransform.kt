package myicsee.core

private const val FULL_TURN = 360
private const val HALF_TURN = 180
private const val QUARTER_TURN = 90
private const val THREE_QUARTERS = 270

/** Maps source boxes to the measured video rectangle in normalized view coordinates.
 * Rotation is clockwise; mirroring is horizontal after rotation. No crop/zoom is assumed.
 */
class DetectionOverlayTransform(
    private val videoRect: NormalizedBox,
    private val rotation: Int,
    private val mirror: Boolean,
) {
    init {
        require(videoRect.valid())
        require(rotation == 0 || rotation == QUARTER_TURN || rotation == HALF_TURN || rotation == THREE_QUARTERS)
    }

    fun toView(source: NormalizedBox): NormalizedBox? {
        if (!source.valid()) return null
        val rotated = rotate(source, rotation)
        val displayed = if (mirror) reflect(rotated) else rotated

        fun x(value: Float) = videoRect.left + value * (videoRect.right - videoRect.left)

        fun y(value: Float) = videoRect.top + value * (videoRect.bottom - videoRect.top)
        return NormalizedBox(x(displayed.left), y(displayed.top), x(displayed.right), y(displayed.bottom))
            .takeIf { it.valid() }
    }

    /** Zone editing rejects boxes crossing the letterbox bars instead of silently changing them. */
    fun toSource(view: NormalizedBox): NormalizedBox? {
        val invalidLeftEdge = !view.valid() || view.left < videoRect.left
        val outside = view.right > videoRect.right || view.top < videoRect.top || view.bottom > videoRect.bottom
        if (invalidLeftEdge || outside) {
            return null
        }

        fun x(value: Float) = (value - videoRect.left) / (videoRect.right - videoRect.left)

        fun y(value: Float) = (value - videoRect.top) / (videoRect.bottom - videoRect.top)
        val displayed = NormalizedBox(x(view.left), y(view.top), x(view.right), y(view.bottom))
        val rotated = if (mirror) reflect(displayed) else displayed
        return rotate(rotated, (FULL_TURN - rotation) % FULL_TURN).takeIf { it.valid() }
    }

    private fun reflect(box: NormalizedBox) = NormalizedBox(1f - box.right, box.top, 1f - box.left, box.bottom)

    private fun rotate(
        box: NormalizedBox,
        degrees: Int,
    ): NormalizedBox =
        when (degrees) {
            0 -> box
            QUARTER_TURN -> NormalizedBox(1f - box.bottom, box.left, 1f - box.top, box.right)
            HALF_TURN -> NormalizedBox(1f - box.right, 1f - box.bottom, 1f - box.left, 1f - box.top)
            else -> NormalizedBox(box.top, 1f - box.right, box.bottom, 1f - box.left)
        }

    companion object {
        /** Bounds are in the overlay's pixel coordinate space; clipped or degenerate video is unsupported. */
        @JvmStatic
        fun fromMeasuredBounds(
            width: Int,
            height: Int,
            bounds: PixelBounds,
            rotation: Int,
            mirror: Boolean,
        ): DetectionOverlayTransform? {
            val horizontal = bounds.left >= 0 && bounds.right <= width && bounds.right > bounds.left
            val vertical = bounds.top >= 0 && bounds.bottom <= height && bounds.bottom > bounds.top
            val supported = rotation in listOf(0, QUARTER_TURN, HALF_TURN, THREE_QUARTERS)
            if (!horizontal || !vertical || !supported) return null
            val rect =
                NormalizedBox(
                    bounds.left.toFloat() / width,
                    bounds.top.toFloat() / height,
                    bounds.right.toFloat() / width,
                    bounds.bottom.toFloat() / height,
                )
            return if (rect.valid()) DetectionOverlayTransform(rect, rotation, mirror) else null
        }
    }
}
