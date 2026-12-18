package myicsee.core

private const val BYTE_MASK = 255
private const val LINEAR_BIAS = 8
private const val QUANTIZATION_MASK = 15
private const val SEGMENT_BIAS = 264
private const val SEGMENT_MASK = 7
private const val SEGMENT_SHIFT = 4
private const val SIGN_BIT = 128
private const val XOR_MASK = 0x55

/** G.711 A-law (8 kHz mono) to signed PCM16. Bounded packets, no Android dependency. */
object G711ArchiveAudio {
    const val SAMPLE_RATE = 8000
    const val MAX_PACKET = 4096

    @JvmStatic fun decode(value: Byte): Short {
        val a = (value.toInt() and BYTE_MASK) xor XOR_MASK
        val segment = (a shr SEGMENT_SHIFT) and SEGMENT_MASK
        var magnitude = (a and QUANTIZATION_MASK) shl SEGMENT_SHIFT
        magnitude += if (segment == 0) LINEAR_BIAS else SEGMENT_BIAS
        if (segment > 1) magnitude = magnitude shl (segment - 1)
        return (if ((a and SIGN_BIT) != 0) magnitude else -magnitude).toShort()
    }

    @JvmStatic fun decodeBlock(bytes: ByteArray): ShortArray {
        require(bytes.size in 1..MAX_PACKET)
        return ShortArray(bytes.size) { decode(bytes[it]) }
    }
}
