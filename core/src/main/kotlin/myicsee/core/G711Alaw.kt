package myicsee.core

/** G.711 A-law for signed 16-bit PCM, 8 kHz mono. No Android dependency. */
object G711Alaw {
    const val SAMPLES_PER_PACKET = 320
    @JvmStatic fun encode(sample: Short): Byte {
        var pcm = sample.toInt() shr 3
        val mask = if (pcm >= 0) 0xd5 else { pcm = -pcm - 1; 0x55 }
        var segment = 0
        var end = 31
        while (pcm > end && segment < 7) { segment++; end = (end shl 1) or 1 }
        val quantization = (pcm shr (if (segment < 2) 1 else segment)) and 15
        return (((segment shl 4) or quantization) xor mask).toByte()
    }
    @JvmStatic fun encodeBlock(samples: ShortArray): ByteArray {
        require(samples.size == SAMPLES_PER_PACKET)
        return ByteArray(samples.size) { encode(samples[it]) }
    }
    /** XM talk media payload: 8-byte media header + 40 ms A-law. */
    @JvmStatic fun talkPayload(alaw: ByteArray): ByteArray {
        require(alaw.size == SAMPLES_PER_PACKET)
        return byteArrayOf(0,0,1,0xfa.toByte(),14,2,64,1) + alaw
    }
}
