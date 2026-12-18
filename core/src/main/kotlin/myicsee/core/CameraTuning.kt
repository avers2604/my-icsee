package myicsee.core

private const val BYTE_MASK = 255
private const val HIGH_BYTE_MASK = 0xff00
private const val MAX_PERCENT = 100
private const val NIBBLE_MASK = 15
private const val WORD_MASK = 65535

/** Strict representation checks for paired gain and packed sharpness values. */
object CameraTuning {
    private fun integer(
        value: Any?,
        min: Int,
        max: Int,
    ): Int? {
        val n =
            when (value) {
                is Int -> value.toLong()
                is Long -> value
                else -> return null
            }
        return n.takeIf { it in min.toLong()..max.toLong() }?.toInt()
    }

    @JvmStatic fun sharpness(raw: Any?): Int? =
        integer(raw, 0, WORD_MASK)?.let {
            (it and BYTE_MASK).takeIf { n ->
                n in
                    0..NIBBLE_MASK
            }
        }

    @JvmStatic fun patchSharpness(
        raw: Any?,
        expected: Int,
        target: Int,
    ): Int? {
        if (target !in 0..NIBBLE_MASK || expected == target || sharpness(raw) != expected) return null
        return (checkNotNull(integer(raw, 0, WORD_MASK)) and HIGH_BYTE_MASK) or target
    }

    @JvmStatic fun pairedVolume(
        left: Any?,
        right: Any?,
        minimum: Int,
    ): Int? {
        require(minimum in 0..1)
        val l = integer(left, minimum, MAX_PERCENT) ?: return null
        return l.takeIf { integer(right, minimum, MAX_PERCENT) == it }
    }
}
