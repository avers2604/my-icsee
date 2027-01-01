package myicsee.app.camera

import android.content.Context
import android.graphics.Bitmap
import myicsee.core.DetectionKind
import myicsee.core.LocalDetection
import myicsee.core.NormalizedBox
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest

internal const val PERSON_EDGE = 320
private const val PERSON_LIMIT = 25
private const val BOX_COORDINATES = 4
private const val RIGHT_INDEX = 3
private const val COUNT_INDEX = 3
private const val CHANNELS = 3
private const val PIXEL_BYTE = 8
private const val PIXEL_RED = 16
private const val PADDING: Byte = 0x7f
private const val MIN_SCORE = .50f
private const val MODEL_PATH = "vision/efficientdet-lite0.tflite"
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
        if (category != 0f) return null
        return detection(DetectionKind.PERSON, score, output)
    }

    fun other(category: Float, score: Float, output: FloatArray): VisionObject? {
        if (cocoSignal(category) == null) return null
        return VisionObject(category.toInt(), detection(DetectionKind.OTHER, score, output) ?: return null)
    }

    private fun detection(kind: DetectionKind, score: Float, output: FloatArray): LocalDetection? {
        if (score !in MIN_SCORE..1f || output.size != BOX_COORDINATES) return null
        if (!output.all { it.isFinite() }) return null

        fun x(i: Int) = ((output[i] * PERSON_EDGE - left) / width).coerceIn(0f, 1f)

        fun y(i: Int) = ((output[i] * PERSON_EDGE - top) / height).coerceIn(0f, 1f)
        val box = NormalizedBox(x(1), y(0), x(RIGHT_INDEX), y(2))
        return if (box.left < box.right &&
            box.top < box.bottom
        ) {
            LocalDetection(kind, score, box)
        } else {
            null
        }
    }
}

/** The bundled model is immutable. Map the exact APK slice so clean pages can be reclaimed. */
internal object VisionWeights {
    fun open(context: Context): ByteBuffer {
        val buffer = try {
            context.assets.openFd(MODEL_PATH).use { asset ->
                check(asset.length == MODEL_BYTES.toLong())
                FileInputStream(asset.fileDescriptor).channel.use { channel ->
                    channel.map(FileChannel.MapMode.READ_ONLY, asset.startOffset, asset.length)
                }
            }
        } catch (_: IOException) {
            // Compressed assets have no file descriptor. Avoid a full-size temporary heap array.
            context.assets.open(MODEL_PATH).use { stream(it) }
        }
        val digest = MessageDigest.getInstance("SHA-256").apply { update(buffer.duplicate()) }
        check(digest.digest().joinToString("") { "%02x".format(it) } == MODEL_HASH)
        return buffer.order(ByteOrder.nativeOrder())
    }

    internal fun stream(source: InputStream): ByteBuffer {
        val buffer = ByteBuffer.allocateDirect(MODEL_BYTES)
        val chunk = ByteArray(DEFAULT_BUFFER_SIZE)
        while (buffer.hasRemaining()) {
            val n = source.read(chunk, 0, minOf(buffer.remaining(), chunk.size))
            check(n > 0)
            buffer.put(chunk, 0, n)
        }
        check(source.read() == -1)
        buffer.rewind()
        return buffer
    }
}

/** Reuse the RGB tensor for a fixed surface shape. Only the active rectangle changes. */
internal class VisionRgb(private val shape: VisionInput) : AutoCloseable {
    val pixels = IntArray(shape.width * shape.height)
    private val row = ByteArray(PERSON_EDGE * CHANNELS)
    val tensor: ByteBuffer = ByteBuffer.allocateDirect(PERSON_EDGE * row.size).order(ByteOrder.nativeOrder())
    private val first = (shape.top * PERSON_EDGE + shape.left) * CHANNELS

    init {
        if (pixels.size != PERSON_EDGE * PERSON_EDGE) fill(PADDING)
    }

    private fun fill(value: Byte) {
        row.fill(value)
        tensor.clear()
        repeat(PERSON_EDGE) { tensor.put(row) }
        tensor.rewind()
    }

    fun pack() {
        tensor.clear()
        var index = 0
        var offset = first
        repeat(shape.height) {
            var j = 0
            repeat(shape.width) {
                val pixel = pixels[index++]
                row[j++] = (pixel ushr PIXEL_RED).toByte()
                row[j++] = (pixel ushr PIXEL_BYTE).toByte()
                row[j++] = pixel.toByte()
            }
            tensor.position(offset)
            tensor.put(row, 0, j)
            offset += row.size
        }
        tensor.rewind()
    }

    override fun close() {
        pixels.fill(0)
        fill(0)
    }
}

/** Fixed bundled weights only. One CPU interpreter per explicitly started foreground session. */
internal class PhoneDetector private constructor(
    private val engine: Interpreter,
    private val shape: VisionInput,
) : AutoCloseable {
    private val rgb = VisionRgb(shape)
    private val inputs = arrayOf<Any>(rgb.tensor)
    private val boxes = Array(1) { Array(PERSON_LIMIT) { FloatArray(BOX_COORDINATES) } }
    private val classes = Array(1) { FloatArray(PERSON_LIMIT) }
    private val scores = Array(1) { FloatArray(PERSON_LIMIT) }
    private val count = FloatArray(1)
    private val outputs = mutableMapOf<Int, Any>(0 to boxes, 1 to classes, 2 to scores, COUNT_INDEX to count)

    // Sample the already scaled frame, before letterbox padding. No second readback.
    fun lightLevel() = frameLuma(rgb.pixels)

    fun detect(frame: Bitmap, objects: MutableList<VisionObject>? = null): List<LocalDetection> {
        objects?.clear()
        require(frame.width == shape.width && frame.height == shape.height)
        frame.getPixels(rgb.pixels, 0, shape.width, 0, 0, shape.width, shape.height)
        rgb.pack()
        engine.runForMultipleInputsOutputs(inputs, outputs)
        val size = count[0].toInt()
        check(size in 0..PERSON_LIMIT && size.toFloat() == count[0])
        var people: ArrayList<LocalDetection>? = null
        for (i in 0 until size) {
            if (classes[0][i] != 0f) {
                if (objects != null) shape.other(classes[0][i], scores[0][i], boxes[0][i])?.let(objects::add)
                continue
            }
            val person = shape.person(classes[0][i], scores[0][i], boxes[0][i]) ?: continue
            if (people == null) people = ArrayList()
            people.add(person)
        }
        return people ?: emptyList()
    }

    override fun close() {
        rgb.close()
        engine.close()
    }

    companion object {
        fun open(
            context: Context,
            shape: VisionInput,
        ): PhoneDetector {
            val engine = Interpreter(VisionWeights.open(context), Interpreter.Options().setNumThreads(2))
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
