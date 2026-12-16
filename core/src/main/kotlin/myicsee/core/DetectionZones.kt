package myicsee.core

/** Immutable rectangular zones in original normalized frame coordinates. Exclusions win. */
class DetectionZones(
    inclusions: List<NormalizedBox> = emptyList(),
    exclusions: List<NormalizedBox> = emptyList()
) {
    private val included = inclusions.toList()
    private val excluded = exclusions.toList()

    init {
        require(included.size <= 8 && excluded.size <= 8)
        require(included.all { it.valid() } && excluded.all { it.valid() })
    }

    /** Null denotes invalid detector output, even for detections outside the monitored area. */
    fun filter(detections: List<LocalDetection>): List<LocalDetection>? {
        if (detections.size > 64 || detections.any {
                !it.confidence.isFinite() || it.confidence !in 0f..1f || !it.box.valid()
            }) return null
        return detections.filter { detection ->
            val box = detection.box
            val x = (box.left + box.right) / 2f
            val y = (box.top + box.bottom) / 2f
            (included.isEmpty() || included.any { contains(it, x, y) }) &&
                excluded.none { contains(it, x, y) }
        }
    }

    private fun contains(box: NormalizedBox, x: Float, y: Float) =
        x in box.left..box.right && y in box.top..box.bottom
}
