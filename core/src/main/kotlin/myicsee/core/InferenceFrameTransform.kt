package myicsee.core

import kotlin.math.roundToInt

/** RGB888 letterbox for a local model. Geometry uses the original unrotated frame as reference. */
class InferenceFrameTransform private constructor(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val rotation: Int,
    val modelWidth: Int,
    val modelHeight: Int,
    val contentWidth: Int,
    val contentHeight: Int
) {
    val padLeft = (modelWidth - contentWidth) / 2
    val padTop = (modelHeight - contentHeight) / 2
    private val rotatedWidth = if (rotation % 180 == 0) sourceWidth else sourceHeight
    private val rotatedHeight = if (rotation % 180 == 0) sourceHeight else sourceWidth

    /** Borrowed input, caller-owned exact-size output. No array retained; input and output cannot alias. */
    fun writeRgb(input: ByteArray, rowStride: Int, output: ByteArray, padding: Byte = 0): Boolean {
        if (input === output || output.size != modelWidth * modelHeight * 3) return false
        if (rowStride !in sourceWidth * 3..MAX_INPUT_BYTES || input.size > MAX_INPUT_BYTES) return false
        val required = (sourceHeight - 1L) * rowStride + sourceWidth * 3L
        if (required > input.size) return false
        output.fill(padding)
        for (y in 0 until contentHeight) {
            val ry = ((2 * y + 1) * rotatedHeight) / (2 * contentHeight)
            for (x in 0 until contentWidth) {
                val rx = ((2 * x + 1) * rotatedWidth) / (2 * contentWidth)
                val source = sourceOffset(rx, ry, rowStride)
                val target = ((y + padTop) * modelWidth + x + padLeft) * 3
                output[target] = input[source]
                output[target + 1] = input[source + 1]
                output[target + 2] = input[source + 2]
            }
        }
        return true
    }

    private fun sourceOffset(x: Int, y: Int, stride: Int): Int = when (rotation) {
        0 -> y * stride + x * 3
        90 -> (sourceHeight - 1 - x) * stride + y * 3
        180 -> (sourceHeight - 1 - y) * stride + (sourceWidth - 1 - x) * 3
        else -> x * stride + (sourceWidth - 1 - y) * 3
    }

    /** Clip model-space boxes to actual image content, then undo clockwise rotation. */
    fun toSource(box: NormalizedBox): NormalizedBox? {
        if (!box.valid()) return null
        fun x(value: Float) = ((value * modelWidth - padLeft) / contentWidth).coerceIn(0f, 1f)
        fun y(value: Float) = ((value * modelHeight - padTop) / contentHeight).coerceIn(0f, 1f)
        val l = x(box.left); val r = x(box.right)
        val t = y(box.top); val b = y(box.bottom)
        if (r <= l || b <= t) return null
        return when (rotation) {
            0 -> NormalizedBox(l, t, r, b)
            90 -> NormalizedBox(t, 1f-r, b, 1f-l)
            180 -> NormalizedBox(1f-r, 1f-b, 1f-l, 1f-t)
            else -> NormalizedBox(1f-b, l, 1f-t, r)
        }.takeIf { it.valid() }
    }

    companion object {
        private const val MAX_INPUT_BYTES = 32 * 1024 * 1024
        private const val MAX_SOURCE_PIXELS = 8 * 1024 * 1024
        private const val MAX_MODEL_SIDE = 640

        fun create(width: Int, height: Int, rotation: Int, modelWidth: Int, modelHeight: Int): InferenceFrameTransform? {
            if (width !in 1..8192 || height !in 1..8192 || width.toLong() * height > MAX_SOURCE_PIXELS) return null
            if (rotation !in setOf(0, 90, 180, 270)) return null
            if (modelWidth !in 1..MAX_MODEL_SIDE || modelHeight !in 1..MAX_MODEL_SIDE) return null
            val rw = if (rotation % 180 == 0) width else height
            val rh = if (rotation % 180 == 0) height else width
            val scale = minOf(modelWidth.toDouble() / rw, modelHeight.toDouble() / rh)
            val cw = (rw * scale).roundToInt().coerceIn(1, modelWidth)
            val ch = (rh * scale).roundToInt().coerceIn(1, modelHeight)
            return InferenceFrameTransform(width, height, rotation, modelWidth, modelHeight, cw, ch)
        }
    }
}
