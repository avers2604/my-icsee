package myicsee.core

import java.nio.ByteBuffer

fun main() {
    var now = 100L
    var calls = 0
    var mode = 0
    var borrowed: ByteArray? = null
    lateinit var pipeline: LocalYuvInference

    fun outputs() =
        mapOf(
            "detection_boxes" to OnnxFloatTensor(longArrayOf(1, 1, 4), floatArrayOf(.1f, .1f, .9f, .9f)),
            "detection_classes" to OnnxFloatTensor(longArrayOf(1, 1), floatArrayOf(7f)),
            "detection_scores" to OnnxFloatTensor(longArrayOf(1, 1), floatArrayOf(.9f)),
            "num_detections" to OnnxFloatTensor(longArrayOf(1), floatArrayOf(1f)),
        )
    pipeline =
        LocalYuvInference(2, 2, 1, mapOf(7 to "person"), { now }) { rgb ->
            calls++
            check(rgb.size == 12 && rgb.all { (it.toInt() and 255) == 255 })
            if (borrowed != null) check(borrowed === rgb)
            borrowed = rgb
            when (mode) {
                1 -> throw IllegalStateException("fixture failure")
                2 -> emptyMap()
                3 -> {
                    pipeline.stop()
                    pipeline.start(2)
                    outputs()
                }
                4 -> {
                    now += 501
                    outputs()
                }
                else -> outputs()
            }
        }
    val transform = checkNotNull(InferenceFrameTransform.create(2, 2, 0, 2, 2))

    fun plane(
        value: Int,
        size: Int,
        stride: Int,
    ) = Yuv420Plane(ByteBuffer.wrap(ByteArray(size) { value.toByte() }), stride, 1)
    val y = plane(235, 4, 2)
    val uv = plane(128, 1, 1)

    fun frame(
        epoch: Long = 1,
        capture: Long = now,
        luma: Yuv420Plane = y,
    ) = pipeline.process(epoch, capture, YuvInput(transform, luma, uv, uv, YuvColor.BT601_LIMITED))
    check(frame() == null && calls == 0)
    pipeline.start(1)
    check(frame()?.state == PersonState.CONFIRMING)
    check(borrowed!!.all { it == 0.toByte() })
    check(frame() == null && calls == 1)
    now = 350
    check(frame()?.state == PersonState.CONFIRMING)
    now = 600
    check(frame()?.state == PersonState.PRESENT)
    now = 850
    check(frame(luma = plane(235, 1, 2))?.state == PersonState.UNAVAILABLE && calls == 3)
    now = 1100
    mode = 1
    check(frame()?.state == PersonState.UNAVAILABLE)
    check(borrowed!!.all { it == 0.toByte() })
    now = 1350
    mode = 2
    check(frame()?.state == PersonState.UNAVAILABLE)
    now = 1600
    mode = 3
    check(frame() == null)
    check(pipeline.current().state == PersonState.UNAVAILABLE)
    now = 1850
    mode = 0
    check(frame() == null)
    check(frame(2)?.state == PersonState.CONFIRMING)
    now = 2100
    mode = 4
    check(frame(2)?.state == PersonState.UNAVAILABLE)
    check(borrowed!!.all { it == 0.toByte() })
    now = 2900
    mode = 0
    check(frame(2)?.state == PersonState.CONFIRMING)
    pipeline.stop()
    check(frame(2) == null)
    println("Local YUV inference fixtures passed")
}
