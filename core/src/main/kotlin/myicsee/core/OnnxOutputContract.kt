package myicsee.core

/** Borrowed FLOAT32 tensor from an already reviewed runtime; owner must verify dtype before extraction. */
class OnnxFloatTensor(val shape: LongArray, val values: FloatArray)

/** Borrowed canonical arrays, valid only during the synchronous caller-owned result lifetime. */
class OnnxDetectionOutput internal constructor(
    val capacity: Int,
    val count: Float,
    val boxes: FloatArray,
    val classes: FloatArray,
    val scores: FloatArray
)

/** Exact named-output shape gate for the selected SSD MobileNet candidate.
 * Does not establish class IDs, box semantics, score validity or runtime compatibility.
 */
object OnnxOutputContract {
    // Actual SSD-MobileNet API30 output has 100 slots; active work stays bounded to 64.
    internal const val MAX_CAPACITY = 100
    internal const val MAX_ACTIVE = 64
    private val names = setOf("detection_boxes", "detection_classes", "detection_scores", "num_detections")

    fun read(outputs: Map<String, OnnxFloatTensor>): OnnxDetectionOutput? {
        if (outputs.keys != names) return null
        val boxes = outputs.getValue("detection_boxes")
        val classes = outputs.getValue("detection_classes")
        val scores = outputs.getValue("detection_scores")
        val count = outputs.getValue("num_detections")
        val shape = boxes.shape
        if (shape.size != 3 || shape[0] != 1L || shape[1] !in 1L..MAX_CAPACITY.toLong() || shape[2] != 4L) return null
        val capacity = shape[1].toInt()
        if (boxes.values.size != capacity * 4 || !vector(classes, capacity) || !vector(scores, capacity)) return null
        if (count.shape.size != 1 || count.shape[0] != 1L || count.values.size != 1) return null
        val n = count.values[0]
        if (!n.isFinite() || n < 0f || n > minOf(capacity, MAX_ACTIVE) || n != n.toInt().toFloat()) return null
        return OnnxDetectionOutput(capacity, n, boxes.values, classes.values, scores.values)
    }

    private fun vector(tensor: OnnxFloatTensor, capacity: Int): Boolean =
        tensor.shape.size == 2 && tensor.shape[0] == 1L && tensor.shape[1] == capacity.toLong() &&
            tensor.values.size == capacity
}
