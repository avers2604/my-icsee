package myicsee.app.camera

import android.content.Context
import android.graphics.Bitmap
import myicsee.core.DetectionKind
import myicsee.core.LocalDetection
import myicsee.core.NormalizedBox
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

internal const val PERSON_EDGE = 320
private const val PERSON_LIMIT = 25
private const val BOX_COORDINATES = 4
private const val RIGHT_INDEX = 3
private const val COUNT_INDEX = 3
private const val CHANNELS = 3
private const val PIXEL_BYTE = 8
private const val PIXEL_RED = 16
private const val PADDING = 0x7f7f7f
private const val MIN_SCORE = .50f
private const val MODEL_BYTES = 4563519
private const val MODEL_HASH = "2e04c53bfeac0ac2a30c057c7e2a777594ce39baaac35a92f74fb1e8c4fc4e0b"

/** Undo the same integer letterbox used for inference. Detector coordinates are y,x,y,x. */
internal class VisionInput(
    val width: Int,
    val height: Int,
) {
    val left = (PERSON_EDGE - width) / 2
    val top = (PERSON_EDGE - height) / 2

    init {
        require(width in 1..PERSON_EDGE && height in 1..PERSON_EDGE)
    }

    fun person(
        category: Float,
        score: Float,
        output: FloatArray,
    ): LocalDetection? {
        if (category != 0f || score !in MIN_SCORE..1f || output.size != BOX_COORDINATES) return null
        if (!output.all { it.isFinite() }) return null

        fun x(i: Int) = ((output[i] * PERSON_EDGE - left) / width).coerceIn(0f, 1f)

        fun y(i: Int) = ((output[i] * PERSON_EDGE - top) / height).coerceIn(0f, 1f)
        val box = NormalizedBox(x(1), y(0), x(RIGHT_INDEX), y(2))
        return if (box.left < box.right &&
            box.top < box.bottom
        ) {
            LocalDetection(DetectionKind.PERSON, score, box)
        } else {
            null
        }
    }
}

/** Fixed bundled weights only. One CPU interpreter per explicitly started foreground session. */
internal class PhoneDetector private constructor(
    private val engine: Interpreter,
    private val shape: VisionInput,
) : AutoCloseable {
    private val pixels = IntArray(PERSON_EDGE * PERSON_EDGE) { PADDING }
    private val input = ByteBuffer.allocateDirect(pixels.size * CHANNELS).order(ByteOrder.nativeOrder())
    private val boxes = Array(1) { Array(PERSON_LIMIT) { FloatArray(BOX_COORDINATES) } }
    private val classes = Array(1) { FloatArray(PERSON_LIMIT) }
    private val scores = Array(1) { FloatArray(PERSON_LIMIT) }
    private val count = FloatArray(1)
    private val outputs = mutableMapOf<Int, Any>(0 to boxes, 1 to classes, 2 to scores, COUNT_INDEX to count)

    fun detect(frame: Bitmap): List<LocalDetection> {
        require(frame.width == shape.width && frame.height == shape.height)
        frame.getPixels(pixels, shape.top * PERSON_EDGE + shape.left, PERSON_EDGE, 0, 0, shape.width, shape.height)
        input.clear()
        for (pixel in pixels) {
            input.put((pixel shr PIXEL_RED).toByte())
            input.put((pixel shr PIXEL_BYTE).toByte())
            input.put(pixel.toByte())
        }
        input.rewind()
        engine.runForMultipleInputsOutputs(arrayOf<Any>(input), outputs)
        val size = count[0].toInt()
        check(size in 0..PERSON_LIMIT && size.toFloat() == count[0])
        return (0 until size).mapNotNull { shape.person(classes[0][it], scores[0][it], boxes[0][it]) }
    }

    override fun close() {
        pixels.fill(0)
        input.clear()
        while (input.hasRemaining()) input.put(0.toByte())
        engine.close()
    }

    companion object {
        private fun weights(context: Context): ByteBuffer {
            val bytes = context.assets.open("vision/efficientdet-lite0.tflite").use { it.readBytes() }
            check(bytes.size == MODEL_BYTES)
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            check(digest == MODEL_HASH)
            return ByteBuffer.allocateDirect(MODEL_BYTES).order(ByteOrder.nativeOrder()).apply {
                put(bytes)
                rewind()
            }
        }

        fun open(
            context: Context,
            shape: VisionInput,
        ): PhoneDetector {
            val engine = Interpreter(weights(context), Interpreter.Options().setNumThreads(2))
            var ready = false
            try {
                engine.allocateTensors()
                val input = engine.getInputTensor(0)
                check(input.dataType() == DataType.UINT8)
                check(input.shape().contentEquals(intArrayOf(1, PERSON_EDGE, PERSON_EDGE, CHANNELS)))
                val pair = intArrayOf(1, PERSON_LIMIT)
                val contract = listOf(intArrayOf(1, PERSON_LIMIT, BOX_COORDINATES), pair, pair, intArrayOf(1))
                check(engine.outputTensorCount == contract.size)
                contract.forEachIndexed { index, expected ->
                    val output = engine.getOutputTensor(index)
                    check(output.dataType() == DataType.FLOAT32 && output.shape().contentEquals(expected))
                }
                return PhoneDetector(engine, shape).also { ready = true }
            } finally {
                if (!ready) engine.close()
            }
        }
    }
}
