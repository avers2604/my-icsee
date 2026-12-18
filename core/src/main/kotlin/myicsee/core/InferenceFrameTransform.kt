package myicsee.core

import kotlin.math.roundToInt

private const val HALF_TURN = 180
private const val MAX_EDGE = 8192
private const val QUARTER_TURN = 90
private const val RGB_CHANNELS = 3
private const val RGB_STRIDE = 3L
private const val THREE_QUARTERS = 270

/** RGB888 letterbox for a local model. Geometry uses the original unrotated frame as reference. */
class InferenceFrameTransform private constructor(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val rotation: Int,
    val modelWidth: Int,
    val modelHeight: Int,
    content: FrameSize,
) {
    val contentWidth = content.width
    val contentHeight = content.height
    val padLeft = (modelWidth - contentWidth) / 2
    val padTop = (modelHeight - contentHeight) / 2
    private val rotatedWidth = if (rotation % HALF_TURN == 0) sourceWidth else sourceHeight
    private val rotatedHeight = if (rotation % HALF_TURN == 0) sourceHeight else sourceWidth

    /** Borrowed input, caller-owned exact-size output. No array retained; input and output cannot alias. */
    fun writeRgb(
        input: ByteArray,
        rowStride: Int,
        output: ByteArray,
        padding: Byte = 0,
    ): Boolean {
        if (input === output || output.size != modelWidth * modelHeight * RGB_CHANNELS) return false
        if (rowStride !in sourceWidth * RGB_CHANNELS..MAX_INPUT_BYTES || input.size > MAX_INPUT_BYTES) return false
        val required = (sourceHeight - 1L) * rowStride + sourceWidth * RGB_STRIDE
        if (required > input.size) return false
        output.fill(padding)
        for (y in 0 until contentHeight) {
            val ry = ((2 * y + 1) * rotatedHeight) / (2 * contentHeight)
            for (x in 0 until contentWidth) {
                val rx = ((2 * x + 1) * rotatedWidth) / (2 * contentWidth)
                val source = sourceOffset(rx, ry, rowStride)
                val target = ((y + padTop) * modelWidth + x + padLeft) * RGB_CHANNELS
                output[target] = input[source]
                output[target + 1] = input[source + 1]
                output[target + 2] = input[source + 2]
            }
        }
        return true
    }

    private fun sourceOffset(
        x: Int,
        y: Int,
        stride: Int,
    ): Int =
        when (rotation) {
            0 -> y * stride + x * RGB_CHANNELS
            QUARTER_TURN -> (sourceHeight - 1 - x) * stride + y * RGB_CHANNELS
            HALF_TURN -> (sourceHeight - 1 - y) * stride + (sourceWidth - 1 - x) * RGB_CHANNELS
            else -> x * stride + (sourceWidth - 1 - y) * RGB_CHANNELS
        }

    /** Clip model-space boxes to actual image content, then undo clockwise rotation. */
    fun toSource(box: NormalizedBox): NormalizedBox? {
        if (!box.valid()) return null

        fun x(value: Float) = ((value * modelWidth - padLeft) / contentWidth).coerceIn(0f, 1f)

        fun y(value: Float) = ((value * modelHeight - padTop) / contentHeight).coerceIn(0f, 1f)
        val l = x(box.left)
        val r = x(box.right)
        val t = y(box.top)
        val b = y(box.bottom)
        if (r <= l || b <= t) return null
        return when (rotation) {
            0 -> NormalizedBox(l, t, r, b)
            QUARTER_TURN -> NormalizedBox(t, 1f - r, b, 1f - l)
            HALF_TURN -> NormalizedBox(1f - r, 1f - b, 1f - l, 1f - t)
            else -> NormalizedBox(1f - b, l, 1f - t, r)
        }.takeIf { it.valid() }
    }

    companion object {
        private const val MAX_INPUT_BYTES = 32 * 1024 * 1024
        private const val MAX_SOURCE_PIXELS = 8 * 1024 * 1024
        private const val MAX_MODEL_SIDE = 640

        fun create(
            width: Int,
            height: Int,
            rotation: Int,
            modelWidth: Int,
            modelHeight: Int,
        ): InferenceFrameTransform? {
            if (width !in 1..MAX_EDGE ||
                height !in 1..MAX_EDGE ||
                width.toLong() * height > MAX_SOURCE_PIXELS
            ) {
                return null
            }
            if (rotation !in setOf(0, QUARTER_TURN, HALF_TURN, THREE_QUARTERS)) return null
            if (modelWidth !in 1..MAX_MODEL_SIDE || modelHeight !in 1..MAX_MODEL_SIDE) return null
            val rw = if (rotation % HALF_TURN == 0) width else height
            val rh = if (rotation % HALF_TURN == 0) height else width
            val scale = minOf(modelWidth.toDouble() / rw, modelHeight.toDouble() / rh)
            val cw = (rw * scale).roundToInt().coerceIn(1, modelWidth)
            val ch = (rh * scale).roundToInt().coerceIn(1, modelHeight)
            return InferenceFrameTransform(width, height, rotation, modelWidth, modelHeight, FrameSize(cw, ch))
        }
    }
}
