package myicsee.core

import java.nio.ByteBuffer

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

    fun boxes(kind: ZoneKind): List<NormalizedBox> =
        (if (kind == ZoneKind.INCLUDE) included else excluded).toList()

    /** Versioned, fixed-width binary geometry only; no camera identifier or activation flag. */
    fun encode(): ByteArray {
        val buffer = ByteBuffer.allocate(3 + 16 * (included.size + excluded.size))
        buffer.put(1).put(included.size.toByte()).put(excluded.size.toByte())
        for (box in included + excluded) {
            buffer.putFloat(box.left).putFloat(box.top).putFloat(box.right).putFloat(box.bottom)
        }
        return buffer.array()
    }

    companion object {
        const val MAX_ENCODED_BYTES = 259

        fun decode(bytes: ByteArray): DetectionZones? {
            if (bytes.size !in 3..MAX_ENCODED_BYTES) return null
            val buffer = ByteBuffer.wrap(bytes)
            if (buffer.get().toInt() != 1) return null
            val includedCount = buffer.get().toInt()
            val excludedCount = buffer.get().toInt()
            if (includedCount !in 0..8 || excludedCount !in 0..8 ||
                buffer.remaining() != 16 * (includedCount + excludedCount)) return null
            fun boxes(count: Int) = List(count) {
                NormalizedBox(buffer.float, buffer.float, buffer.float, buffer.float)
            }
            val included = boxes(includedCount)
            val excluded = boxes(excludedCount)
            if (included.any { !it.valid() } || excluded.any { !it.valid() }) return null
            return DetectionZones(included, excluded)
        }
    }
}
