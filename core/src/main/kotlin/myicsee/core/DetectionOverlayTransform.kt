package myicsee.core

/** Maps source boxes to the measured video rectangle in normalized view coordinates.
 * Rotation is clockwise; mirroring is horizontal after rotation. No crop/zoom is assumed.
 */
class DetectionOverlayTransform(
    private val videoRect: NormalizedBox,
    private val rotation: Int,
    private val mirror: Boolean
) {
    init {
        require(videoRect.valid())
        require(rotation == 0 || rotation == 90 || rotation == 180 || rotation == 270)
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
        if (!view.valid() || view.left < videoRect.left || view.right > videoRect.right ||
            view.top < videoRect.top || view.bottom > videoRect.bottom) return null
        fun x(value: Float) = (value - videoRect.left) / (videoRect.right - videoRect.left)
        fun y(value: Float) = (value - videoRect.top) / (videoRect.bottom - videoRect.top)
        val displayed = NormalizedBox(x(view.left), y(view.top), x(view.right), y(view.bottom))
        val rotated = if (mirror) reflect(displayed) else displayed
        return rotate(rotated, (360 - rotation) % 360).takeIf { it.valid() }
    }

    private fun reflect(box: NormalizedBox) = NormalizedBox(1f - box.right, box.top, 1f - box.left, box.bottom)

    private fun rotate(box: NormalizedBox, degrees: Int): NormalizedBox = when (degrees) {
        0 -> box
        90 -> NormalizedBox(1f - box.bottom, box.left, 1f - box.top, box.right)
        180 -> NormalizedBox(1f - box.right, 1f - box.bottom, 1f - box.left, 1f - box.top)
        else -> NormalizedBox(box.top, 1f - box.right, box.bottom, 1f - box.left)
    }
}
