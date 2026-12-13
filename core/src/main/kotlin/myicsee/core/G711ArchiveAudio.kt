package myicsee.core

/** G.711 A-law (8 kHz mono) to signed PCM16. Bounded packets, no Android dependency. */
object G711ArchiveAudio {
    const val SAMPLE_RATE = 8000
    const val MAX_PACKET = 4096
    @JvmStatic fun decode(value: Byte): Short {
        val a = (value.toInt() and 255) xor 0x55
        val segment = (a shr 4) and 7
        var magnitude = (a and 15) shl 4
        magnitude += if (segment == 0) 8 else 264
        if (segment > 1) magnitude = magnitude shl (segment - 1)
        return (if ((a and 128) != 0) magnitude else -magnitude).toShort()
    }
    @JvmStatic fun decodeBlock(bytes: ByteArray): ShortArray {
        require(bytes.size in 1..MAX_PACKET)
        return ShortArray(bytes.size) { decode(bytes[it]) }
    }
}
