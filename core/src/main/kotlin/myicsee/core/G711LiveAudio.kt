package myicsee.core

private const val BITS_PER_BYTE = 8
private const val BYTE_MASK = 255
private const val CSRC_MASK = 15
private const val DYNAMIC_PT = 96
private const val EXTENSION_BIT = 16
private const val FORWARD_WINDOW = 32767
private const val HEADER_BYTES = 12
private const val LAST_PT = 127
private const val MAX_PACKET = 65535
private const val MAX_SAMPLES = 1600
private const val MAX_TICK_DELTA = 80000L
private const val MIN_PACKET = 13
private const val MULAW_BIAS = 132
private const val PADDING_BIT = 32
private const val PCMA_PT = 8
private const val QUANTIZATION_MASK = 15
private const val QUANTIZATION_SHIFT = 3
private const val SAMPLE_PERIOD_US = 125L
private const val SEGMENT_MASK = 7
private const val SEGMENT_SHIFT = 4
private const val SIGN_BIT = 128
private const val SSRC_OFFSET = 8
private const val TIMESTAMP_OFFSET = 4
private const val UINT32_MASK = 0xffffffffL
private const val US_PER_TICK = 125
private const val VERSION_SHIFT = 6
private const val WORD_BYTES = 4
private const val WORD_LAST = 3

object G711LiveAudio {
    fun decodeMuLaw(value: Byte): Short {
        val u = (value.toInt() and BYTE_MASK) xor BYTE_MASK
        val magnitude =
            (
                ((u and QUANTIZATION_MASK) shl QUANTIZATION_SHIFT) + MULAW_BIAS shl
                    ((u ushr SEGMENT_SHIFT) and SEGMENT_MASK)
            ) -
                MULAW_BIAS
        return (if (u and SIGN_BIT != 0)-magnitude else magnitude).toShort()
    }
}

class G711AudioFrame(
    val samples: ShortArray,
    val ptsUs: Long,
    val lostPackets: Int,
)

/** Mono 8 kHz RTP, independent clock; drops late/foreign packets rather than queuing them. */
class G711RtpDecoder(
    private val payloadType: Int,
    private val codec: String,
    expectedSsrc: Long?,
) {
    init {
        require(
            codec in setOf("PCMA", "PCMU") &&
                (
                    payloadType in DYNAMIC_PT..LAST_PT ||
                        payloadType == PCMA_PT &&
                        codec == "PCMA" ||
                        payloadType == 0 &&
                        codec == "PCMU"
                ),
        )
        require(
            expectedSsrc == null || expectedSsrc in 0..UINT32_MASK,
        )
    }

    private var ssrc = expectedSsrc
    private var sequence: Int? = null
    private var timestamp: Long? = null
    private var ticks = 0L
    private var previousSamples = 0
    val sourceSsrc get() = ssrc
    val lastRtpTimestamp get() = timestamp

    private class Packet(
        val raw: ByteArray,
    ) {
        fun u(i: Int) = raw[i].toInt() and BYTE_MASK

        fun u32(i: Int) = (0..WORD_LAST).fold(0L) { n, j -> (n shl BITS_PER_BYTE) or u(i + j).toLong() }

        fun samples(): IntRange? {
            val start = payloadOffset() ?: return null
            val padding = if (u(0) and PADDING_BIT != 0) u(raw.lastIndex) else 0
            if (u(0) and PADDING_BIT != 0 && padding == 0) return null
            val end = raw.size - padding
            val size = end - start
            return if (size in 1..MAX_SAMPLES) start until end else null
        }

        private fun payloadOffset(): Int? {
            var start = HEADER_BYTES + WORD_BYTES * (u(0) and CSRC_MASK)
            val extended = u(0) and EXTENSION_BIT != 0
            val limit = if (extended) raw.size - WORD_BYTES else raw.size
            if (start > limit) return null
            if (extended) {
                start += WORD_BYTES + WORD_BYTES * ((u(start + 2) shl BITS_PER_BYTE) or u(start + WORD_LAST))
            }
            return start
        }
    }

    fun accept(raw: ByteArray): G711AudioFrame? {
        if (raw.size !in MIN_PACKET..MAX_PACKET) return null
        val packet = Packet(raw)
        if (packet.u(0) ushr VERSION_SHIFT != 2 || packet.u(1) and LAST_PT != payloadType) return null
        val observed = packet.u32(SSRC_OFFSET)
        return if (ssrc == null || ssrc == observed) decode(packet, observed) else null
    }

    private fun decode(
        packet: Packet,
        observed: Long,
    ): G711AudioFrame? {
        val region = packet.samples() ?: return null
        val start = region.first
        val raw = packet.raw
        val size = region.last - start + 1
        val seq = (packet.u(2) shl BITS_PER_BYTE) or packet.u(WORD_LAST)
        val ts = packet.u32(TIMESTAMP_OFFSET)
        val distance = sequence?.let { (seq - it) and MAX_PACKET } ?: 1
        val delta = tickDelta(ts, distance) ?: return null
        ticks += delta
        sequence = seq
        timestamp = ts
        ssrc = observed
        previousSamples = size
        val samples =
            ShortArray(size) { i ->
                if (codec ==
                    "PCMA"
                ) {
                    G711ArchiveAudio.decode(raw[start + i])
                } else {
                    G711LiveAudio.decodeMuLaw(raw[start + i])
                }
            }
        return G711AudioFrame(samples, ticks * SAMPLE_PERIOD_US, distance - 1)
    }

    private fun tickDelta(
        ts: Long,
        distance: Int,
    ): Long? {
        if (distance !in 1..FORWARD_WINDOW) return null
        val delta = timestamp?.let { (ts - it) and UINT32_MASK } ?: 0L
        if (timestamp != null && (delta < previousSamples || delta > MAX_TICK_DELTA)) return null
        return delta.takeIf { ticks <= Long.MAX_VALUE / US_PER_TICK - MAX_TICK_DELTA }
    }
}
