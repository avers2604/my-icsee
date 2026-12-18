package myicsee.core

private const val COORDINATES = 4
private const val LABEL_COUNT = 1024
private const val LABEL_LIMIT = 128
private const val LAST_LABEL = 1023
private const val MAX_CLASS_ID = 1023f
private const val MAX_EDGE = 640
private const val RIGHT_OFFSET = 3

/** Explicit postprocessed FLOAT32 contract: normalized [top,left,bottom,right], class IDs, scores, count.
 * Runtime must independently verify model tensor names, shapes, order, types and label provenance.
 */
class LocalDetectionAdapter(
    private val width: Int,
    private val height: Int,
    private val capacity: Int,
    labels: Map<Int, String>,
) {
    private val classesById = labels.toMap()

    init {
        require(width in 1..MAX_EDGE && height in 1..MAX_EDGE && capacity in 1..OnnxOutputContract.MAX_CAPACITY)
        require(classesById.size in 1..LABEL_COUNT && classesById.keys.all { it in 0..LAST_LABEL })
        require(classesById.values.all { it.isNotBlank() && it.length <= LABEL_LIMIT })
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
        scores: FloatArray,
    ): List<LocalDetection>? {
        if (transform.modelWidth != width || transform.modelHeight != height) return null
        if (boxes.size != capacity * COORDINATES || classes.size != capacity || scores.size != capacity) return null
        if (!OnnxOutputContract.validCount(count, capacity)) return null
        val result = ArrayList<LocalDetection>(count.toInt())
        for (i in 0 until count.toInt()) {
            val found = readDetection(i, boxes, classes, scores) ?: return null
            val sourceBox = transform.toSource(found.box) ?: continue
            result.add(LocalDetection(found.kind, found.confidence, sourceBox))
        }
        return result
    }

    private fun readDetection(
        i: Int,
        boxes: FloatArray,
        classes: FloatArray,
        scores: FloatArray,
    ): LocalDetection? {
        val kind = kind(classes[i]) ?: return null
        val confidence = scores[i]
        if (!confidence.isFinite() || confidence !in 0f..1f) return null
        val offset = i * COORDINATES
        val modelBox =
            NormalizedBox(
                boxes[offset + 1],
                boxes[offset],
                boxes[offset + RIGHT_OFFSET],
                boxes[offset + 2],
            )
        return if (modelBox.valid()) LocalDetection(kind, confidence, modelBox) else null
    }

    private fun kind(id: Float): DetectionKind? {
        if (!id.isFinite() || id !in 0f..MAX_CLASS_ID || id != id.toInt().toFloat()) return null
        val label = classesById[id.toInt()] ?: return null
        return if (label == "person") DetectionKind.PERSON else DetectionKind.OTHER
    }
}
