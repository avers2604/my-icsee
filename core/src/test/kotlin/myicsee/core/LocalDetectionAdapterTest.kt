package myicsee.core

fun main() {
    val transform = InferenceFrameTransform.create(1920, 1080, 0, 320, 320)!!
    val labels = mutableMapOf(0 to "person", 2 to "car")
    val adapter = LocalDetectionAdapter(320, 320, 3, labels)
    labels[0] = "car"
    val boxes = floatArrayOf(.25f,.2f,.75f,.6f, .4f,.7f,.6f,.9f, 0f,0f,.1f,.1f)
    val classes = floatArrayOf(0f,2f,0f)
    val scores = floatArrayOf(.9f,.8f,.99f)
    fun parse(count: Float=3f, b: FloatArray=boxes, c: FloatArray=classes, s: FloatArray=scores, t: InferenceFrameTransform=transform) =
        adapter.decode(t,count,b,c,s)
    val results = checkNotNull(parse())
    check(results.size==2 && results[0].kind==DetectionKind.PERSON && results[1].kind==DetectionKind.OTHER)
    check(kotlin.math.abs(results[0].box.top - 10f/180f)<.00001f)
    check(kotlin.math.abs(results[0].box.bottom - 170f/180f)<.00001f)
    check(results[0].confidence==.9f)
    check(parse(0f)!!.isEmpty())
    check(parse(1f, c=floatArrayOf(0f,Float.NaN,Float.NaN))!!.size==1)
    for (count in listOf(-1f,.5f,4f,Float.NaN,Float.POSITIVE_INFINITY)) check(parse(count)==null)
    check(parse(b=boxes.copyOf(11))==null)
    check(parse(c=classes.copyOf(2))==null)
    check(parse(s=scores.copyOf(4))==null)
    check(parse(c=floatArrayOf(1f,2f,0f))==null)
    check(parse(c=floatArrayOf(.5f,2f,0f))==null)
    check(parse(c=floatArrayOf(Float.POSITIVE_INFINITY,2f,0f))==null)
    check(parse(s=floatArrayOf(Float.NaN,.8f,.9f))==null)
    check(parse(s=floatArrayOf(-.1f,.8f,.9f))==null)
    check(parse(s=floatArrayOf(1.1f,.8f,.9f))==null)
    check(parse(b=boxes.copyOf().apply { this[0]=Float.NaN })==null)
    check(parse(b=boxes.copyOf().apply { this[0]=.8f })==null)
    check(parse(b=boxes.copyOf().apply { this[1]=-.1f })==null)
    check(parse(t=InferenceFrameTransform.create(1920,1080,0,256,256)!!)==null)
    check(runCatching { LocalDetectionAdapter(320,320,101,mapOf(0 to "person")) }.isFailure)
    check(runCatching { LocalDetectionAdapter(320,320,3,mapOf(0 to "car")) }.isFailure)
    check(runCatching { LocalDetectionAdapter(320,320,3,mapOf(0 to "person",1 to "person")) }.isFailure)
    check(runCatching { LocalDetectionAdapter(320,320,3,mapOf(-1 to "person")) }.isFailure)
    val large = LocalDetectionAdapter(320, 320, 100, mapOf(0 to "person"))
    val largeBoxes = FloatArray(400) { Float.NaN }
    val largeClasses = FloatArray(100) { Float.NaN }
    val largeScores = FloatArray(100) { Float.NaN }
    check(large.decode(transform, 0f, largeBoxes, largeClasses, largeScores)?.isEmpty() == true)
    repeat(64) { i ->
        boxes.copyInto(largeBoxes, i * 4, 0, 4)
        largeClasses[i] = 0f
        largeScores[i] = .9f
    }
    check(large.decode(transform, 64f, largeBoxes, largeClasses, largeScores)?.size == 64)
    check(large.decode(transform, 65f, largeBoxes, largeClasses, largeScores) == null)
    println("Local detection adapter fixtures passed")
}
