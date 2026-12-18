package myicsee.onnxreview

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.BitmapFactory
import myicsee.core.DetectionKind
import myicsee.core.InferenceFrameTransform
import myicsee.core.LocalDetectionAdapter
import myicsee.core.OnnxFloatTensor
import myicsee.core.OnnxOutputContract
import android.os.Bundle
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Diagnostic only: exact pinned detector, public-domain fixture and synthetic RGB. */
internal object DetectorProbe {
    private const val SIDE = 320
    private const val MODEL_BYTES = 9540809
    private const val MAX_CAPACITY = 100
    // COCO category IDs from the pinned TensorFlow label map; only person is semantically used.
    private val labels = listOf(1,2,3,4,5,6,7,8,9,10,11,13,14,15,16,17,18,19,20,21,22,23,24,25,
        27,28,31,32,33,34,35,36,37,38,39,40,41,42,43,44,46,47,48,49,50,51,52,53,54,55,56,
        57,58,59,60,61,62,63,64,65,67,70,72,73,74,75,76,77,78,79,80,81,82,84,85,86,87,88,89,90)
        .associateWith { if (it == 1) "person" else "other" }
    private val outputs = setOf("detection_boxes", "detection_classes", "detection_scores", "num_detections")

    fun run(context: Context, env: OrtEnvironment, report: Bundle, decoder: Boolean) {
        val model = asset(context, "detector.onnx", MODEL_BYTES,
            "2b79e6a7fb1ec6a33f332b9b10d82d9de4b7b49dcd26b5946921bb356895c954")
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
                val fixture = asset(context, "astronaut.png", 791555,
                    "88431cd9653ccd539741b555fb0a46b61558b301d4110412b5bc28b5e3ea6cb5")
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(fixture, 0, fixture.size, bounds)
                check(bounds.outWidth == 512 && bounds.outHeight == 512)
                val bitmap = checkNotNull(BitmapFactory.decodeByteArray(fixture, 0, fixture.size))
                val pixels = IntArray(512 * 512)
                try {
                    check(bitmap.width == 512 && bitmap.height == 512)
                    bitmap.getPixels(pixels, 0, 512, 0, 0, 512, 512)
                } finally {
                    bitmap.recycle()
                }
                val source = ByteArray(pixels.size * 3)
                for (i in pixels.indices) {
                    check(pixels[i] ushr 24 == 255)
                    source[i * 3] = (pixels[i] ushr 16).toByte()
                    source[i * 3 + 1] = (pixels[i] ushr 8).toByte()
                    source[i * 3 + 2] = pixels[i].toByte()
                }
                val transform = checkNotNull(InferenceFrameTransform.create(512, 512, 0, SIDE, SIDE))
                val packed = ByteArray(SIDE * SIDE * 3)
                check(transform.writeRgb(source, 512 * 3, packed))
                rgb.clear()
                rgb.put(packed)
                rgb.rewind()
                report.putString("positive", evaluate(env, session, rgb, shape, transform))
                if (decoder) {
                    asset(context, "decoder.mp4", 1540, "8f4a4257e3b48d4533bbc6040c2ea8c61d7d0685453fd696e4271959e245c4e3")
                    report.putString("decoder", DecoderProbe.run(context, labels) { packedRgb ->
                        rgb.clear()
                        rgb.put(packedRgb)
                        rgb.rewind()
                        runTensors(env, session, rgb, shape)
                    })
                }
            }
        }
        report.putString("detector", "PASS")
    }

    private fun asset(context: Context, name: String, size: Int, expected: String): ByteArray {
        val bytes = ByteArray(size)
        context.assets.open(name).use { stream ->
            var offset = 0
            while (offset < bytes.size) {
                val n = stream.read(bytes, offset, bytes.size - offset)
                check(n > 0)
                offset += n
            }
            check(stream.read() == -1)
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        check(digest == expected)
        return bytes
    }

    private fun evaluate(env: OrtEnvironment, session: OrtSession, rgb: ByteBuffer, shape: LongArray,
                         positive: InferenceFrameTransform? = null): String {
        val output = checkNotNull(OnnxOutputContract.read(runTensors(env, session, rgb, shape)))
        val transform = positive ?: checkNotNull(InferenceFrameTransform.create(SIDE, SIDE, 0, SIDE, SIDE))
        val decoded = checkNotNull(LocalDetectionAdapter(SIDE, SIDE, output.capacity, labels)
            .decode(transform, output.count, output.boxes, output.classes, output.scores))
        check(output.capacity == MAX_CAPACITY && decoded.size == output.count.toInt())
        if (positive == null) {
            check(decoded.isEmpty())
            return "${output.capacity},${output.count.toInt()},0"
        }
        // Broad manually selected torso point on the public fixture, not identity recognition.
        val matched = decoded.filter { it.kind == DetectionKind.PERSON &&
            it.box.left <= .45f && it.box.right >= .45f &&
            it.box.top <= .4f && it.box.bottom >= .4f && it.confidence >= .75f }
        val best = matched.maxOfOrNull { (it.confidence * 1000).toInt() } ?: 0
        return "${output.capacity},${output.count.toInt()},0,${matched.size},${best}"
    }

    /** Validate native tensor metadata before copying, while Result still owns the buffers. */
    private fun runTensors(env: OrtEnvironment, session: OrtSession, rgb: ByteBuffer,
                           shape: LongArray): Map<String, OnnxFloatTensor> {
        OnnxTensor.createTensor(env, rgb, shape, OnnxJavaType.UINT8).use { input ->
            session.run(mapOf("inputs" to input)).use { result ->
                val boxes = result.get("detection_boxes").orElseThrow() as OnnxTensor
                val dims = boxes.info.shape
                check(dims.size == 3 && dims[0] == 1L && dims[1] == MAX_CAPACITY.toLong() && dims[2] == 4L)
                val capacity = dims[1].toInt()
                val classesShape = longArrayOf(1, capacity.toLong())
                return mapOf(
                    "detection_boxes" to OnnxFloatTensor(dims.copyOf(), floats(boxes, dims, capacity * 4)),
                    "detection_classes" to OnnxFloatTensor(classesShape, floats(
                        result.get("detection_classes").orElseThrow() as OnnxTensor, classesShape, capacity)),
                    "detection_scores" to OnnxFloatTensor(classesShape.copyOf(), floats(
                        result.get("detection_scores").orElseThrow() as OnnxTensor, classesShape, capacity)),
                    "num_detections" to OnnxFloatTensor(longArrayOf(1), floats(
                        result.get("num_detections").orElseThrow() as OnnxTensor, longArrayOf(1), 1))
                )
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
