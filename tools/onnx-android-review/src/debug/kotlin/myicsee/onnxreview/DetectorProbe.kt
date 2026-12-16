package myicsee.onnxreview

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.os.Bundle
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Diagnostic only: exact pinned detector, synthetic RGB, no camera or actuation. */
internal object DetectorProbe {
    private const val SIDE = 320
    private const val MODEL_BYTES = 9540809
    private const val MAX_CAPACITY = 4096
    private val outputs = setOf("detection_boxes", "detection_classes", "detection_scores", "num_detections")

    fun run(context: Context, env: OrtEnvironment, report: Bundle) {
        val model = ByteArray(MODEL_BYTES)
        context.assets.open("detector.onnx").use { stream ->
            var offset = 0
            while (offset < model.size) {
                val n = stream.read(model, offset, model.size - offset)
                check(n > 0)
                offset += n
            }
            check(stream.read() == -1)
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(model)
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        check(digest == "2b79e6a7fb1ec6a33f332b9b10d82d9de4b7b49dcd26b5946921bb356895c954")
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(1)
            options.setInterOpNumThreads(1)
            options.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.NO_OPT)
            env.createSession(model, options).use { session ->
                check(session.inputNames == setOf("inputs"))
                check(session.outputNames == outputs)
                val input = session.inputInfo.getValue("inputs").info as TensorInfo
                check(input.type == OnnxJavaType.UINT8)
                val shape = longArrayOf(1, SIDE.toLong(), SIDE.toLong(), 3)
                check(input.shape.size == shape.size)
                check(input.shape.indices.all { input.shape[it] < 0 || input.shape[it] == shape[it] })
                val rgb = ByteBuffer.allocateDirect(SIDE * SIDE * 3).order(ByteOrder.nativeOrder())
                for (i in 0 until rgb.capacity()) rgb.put(0.toByte())
                rgb.rewind()
                report.putString("blank", evaluate(env, session, rgb, shape))
                rgb.clear()
                for (y in 0 until SIDE) for (x in 0 until SIDE) {
                    rgb.put((x * 255 / (SIDE - 1)).toByte())
                    rgb.put((y * 255 / (SIDE - 1)).toByte())
                    rgb.put(((x + y) % 256).toByte())
                }
                rgb.rewind()
                report.putString("gradient", evaluate(env, session, rgb, shape))
            }
        }
        report.putString("detector", "PASS")
    }

    private fun evaluate(env: OrtEnvironment, session: OrtSession, rgb: ByteBuffer, shape: LongArray): String {
        OnnxTensor.createTensor(env, rgb, shape, OnnxJavaType.UINT8).use { input ->
            session.run(mapOf("inputs" to input)).use { result ->
                val boxes = result.get("detection_boxes").orElseThrow() as OnnxTensor
                val dims = boxes.info.shape
                check(dims.size == 3 && dims[0] == 1L && dims[1] in 1L..MAX_CAPACITY.toLong() && dims[2] == 4L)
                val capacity = dims[1].toInt()
                val b = floats(boxes, dims, capacity * 4)
                val classes = floats(result.get("detection_classes").orElseThrow() as OnnxTensor,
                    longArrayOf(1, capacity.toLong()), capacity)
                val scores = floats(result.get("detection_scores").orElseThrow() as OnnxTensor,
                    longArrayOf(1, capacity.toLong()), capacity)
                val n = floats(result.get("num_detections").orElseThrow() as OnnxTensor, longArrayOf(1), 1)[0]
                check(n.isFinite() && n >= 0f && n <= capacity && n == n.toInt().toFloat())
                var invalidBoxes = 0
                for (i in 0 until n.toInt()) {
                    val cls = classes[i]
                    check(cls.isFinite() && cls >= 0f && cls <= 1023f && cls == cls.toInt().toFloat())
                    check(scores[i].isFinite() && scores[i] in 0f..1f)
                    val at = i * 4
                    check((at until at + 4).all { b[it].isFinite() })
                    if ((at until at + 4).any { b[it] !in 0f..1f } ||
                        b[at + 2] <= b[at] || b[at + 3] <= b[at + 1]) invalidBoxes++
                }
                // Report evidence rather than silently truncating or clamping incompatible output.
                return "${capacity},${n.toInt()},${invalidBoxes}"
            }
        }
    }

    private fun floats(tensor: OnnxTensor, shape: LongArray, count: Int): FloatArray {
        check(tensor.info.type == OnnxJavaType.FLOAT && tensor.info.shape.contentEquals(shape))
        check(tensor.info.numElements == count.toLong())
        val buffer = checkNotNull(tensor.floatBuffer)
        check(buffer.remaining() == count)
        return FloatArray(count).also { buffer.get(it) }
    }
}
