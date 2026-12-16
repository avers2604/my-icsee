package myicsee.core

fun main() {
    val boxes = FloatArray(40)
    val classes = FloatArray(10)
    val scores = FloatArray(10)
    val count = floatArrayOf(2f)
    fun tensor(shape: LongArray, values: FloatArray) = OnnxFloatTensor(shape, values)
    val output = linkedMapOf(
        "detection_scores" to tensor(longArrayOf(1,10), scores),
        "num_detections" to tensor(longArrayOf(1), count),
        "detection_classes" to tensor(longArrayOf(1,10), classes),
        "detection_boxes" to tensor(longArrayOf(1,10,4), boxes)
    )
    val parsed = checkNotNull(OnnxOutputContract.read(output))
    check(parsed.capacity == 10 && parsed.count == 2f)
    check(parsed.boxes === boxes && parsed.classes === classes && parsed.scores === scores)
    fun replace(name: String, value: OnnxFloatTensor) = output + (name to value)
    check(OnnxOutputContract.read(output - "detection_scores") == null)
    check(OnnxOutputContract.read(output + ("extra" to output.values.first())) == null)
    check(OnnxOutputContract.read(replace("detection_boxes", tensor(longArrayOf(2,5,4),boxes))) == null)
    check(OnnxOutputContract.read(replace("detection_boxes", tensor(longArrayOf(1,65,4),FloatArray(260)))) == null)
    check(OnnxOutputContract.read(replace("detection_boxes", tensor(longArrayOf(1,Long.MAX_VALUE,4),boxes))) == null)
    check(OnnxOutputContract.read(replace("detection_boxes", tensor(longArrayOf(1,-1,4),boxes))) == null)
    check(OnnxOutputContract.read(replace("detection_boxes", tensor(longArrayOf(1,10,4),FloatArray(39)))) == null)
    check(OnnxOutputContract.read(replace("detection_classes", tensor(longArrayOf(1,9),classes))) == null)
    check(OnnxOutputContract.read(replace("detection_scores", tensor(longArrayOf(10),scores))) == null)
    check(OnnxOutputContract.read(replace("num_detections", tensor(longArrayOf(1,1),count))) == null)
    for (bad in listOf(-1f,.5f,11f,Float.NaN,Float.POSITIVE_INFINITY)) {
        check(OnnxOutputContract.read(replace("num_detections", tensor(longArrayOf(1),floatArrayOf(bad)))) == null)
    }
    check(OnnxOutputContract.read(replace("num_detections", tensor(longArrayOf(1),floatArrayOf(0f))))?.count == 0f)
    fun detector(capacity: Int, active: Float) = mapOf(
        "detection_boxes" to tensor(longArrayOf(1, capacity.toLong(), 4), FloatArray(capacity * 4)),
        "detection_classes" to tensor(longArrayOf(1, capacity.toLong()), FloatArray(capacity)),
        "detection_scores" to tensor(longArrayOf(1, capacity.toLong()), FloatArray(capacity)),
        "num_detections" to tensor(longArrayOf(1), floatArrayOf(active))
    )
    check(OnnxOutputContract.read(detector(100, 0f))?.capacity == 100)
    check(OnnxOutputContract.read(detector(100, 64f))?.count == 64f)
    check(OnnxOutputContract.read(detector(100, 65f)) == null)
    check(OnnxOutputContract.read(detector(101, 0f)) == null)
    println("ONNX output contract fixtures passed")
}
