package myicsee.core

private const val CODEC_ID = 14
private const val FIRST_SEGMENT_END = 31
private const val FRAME_UNITS = 64
private const val LAST_SEGMENT = 7
private const val NEGATIVE_MASK = 0x55
private const val PCM_SHIFT = 3
private const val POSITIVE_MASK = 0xd5
private const val QUANTIZATION_MASK = 15
private const val SEGMENT_SHIFT = 4

/** G.711 A-law for signed 16-bit PCM, 8 kHz mono. No Android dependency. */
object G711Alaw {
    const val SAMPLES_PER_PACKET = 320

    @JvmStatic fun encode(sample: Short): Byte {
        var pcm = sample.toInt() shr PCM_SHIFT
        val mask =
            if (pcm >= 0) {
                POSITIVE_MASK
            } else {
                pcm = -pcm - 1
                NEGATIVE_MASK
            }
        var segment = 0
        var end = FIRST_SEGMENT_END
        while (pcm > end && segment < LAST_SEGMENT) {
            segment++
            end = (end shl 1) or 1
        }
        val quantization = (pcm shr (if (segment < 2) 1 else segment)) and QUANTIZATION_MASK
        return (((segment shl SEGMENT_SHIFT) or quantization) xor mask).toByte()
    }

    @JvmStatic fun encodeBlock(samples: ShortArray): ByteArray {
        require(samples.size == SAMPLES_PER_PACKET)
        return ByteArray(samples.size) { encode(samples[it]) }
    }

    /** XM talk media payload: 8-byte media header + 40 ms A-law. */
    @JvmStatic fun talkPayload(alaw: ByteArray): ByteArray {
        require(alaw.size == SAMPLES_PER_PACKET)
        return byteArrayOf(0, 0, 1, 0xfa.toByte(), CODEC_ID.toByte(), 2, FRAME_UNITS.toByte(), 1) + alaw
    }
}
