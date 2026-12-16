package myicsee.core

/** Explicit postprocessed FLOAT32 contract: normalized [top,left,bottom,right], class IDs, scores, count.
 * Runtime must independently verify model tensor names, shapes, order, types and label provenance.
 */
class LocalDetectionAdapter(
    private val width: Int,
    private val height: Int,
    private val capacity: Int,
    labels: Map<Int, String>
) {
    private val classesById = labels.toMap()

    init {
        require(width in 1..640 && height in 1..640 && capacity in 1..OnnxOutputContract.MAX_CAPACITY)
        require(classesById.size in 1..1024 && classesById.keys.all { it in 0..1023 })
        require(classesById.values.all { it.isNotBlank() && it.length <= 128 })
        require(classesById.values.count { it == "person" } == 1)
    }

    /** Null means invalid output, not absence. Caller must invalidate the observation on null.
     * Inputs are borrowed synchronously, and unused tensor slots are not interpreted.
     */
    fun decode(
        transform: InferenceFrameTransform,
        count: Float,
        boxes: FloatArray,
        classes: FloatArray,
        scores: FloatArray
    ): List<LocalDetection>? {
        if (transform.modelWidth != width || transform.modelHeight != height) return null
        if (boxes.size != capacity * 4 || classes.size != capacity || scores.size != capacity) return null
        if (!count.isFinite() || count < 0f || count > minOf(capacity, OnnxOutputContract.MAX_ACTIVE) || count != count.toInt().toFloat()) return null
        val result = ArrayList<LocalDetection>(count.toInt())
        for (i in 0 until count.toInt()) {
            val kind = kind(classes[i]) ?: return null
            val confidence = scores[i]
            if (!confidence.isFinite() || confidence !in 0f..1f) return null
            val offset = i * 4
            val modelBox = NormalizedBox(boxes[offset + 1], boxes[offset], boxes[offset + 3], boxes[offset + 2])
            if (!modelBox.valid()) return null
            val sourceBox = transform.toSource(modelBox) ?: continue
            result.add(LocalDetection(kind, confidence, sourceBox))
        }
        return result
    }

    private fun kind(id: Float): DetectionKind? {
        if (!id.isFinite() || id !in 0f..1023f || id != id.toInt().toFloat()) return null
        val label = classesById[id.toInt()] ?: return null
        return if (label == "person") DetectionKind.PERSON else DetectionKind.OTHER
    }
}
