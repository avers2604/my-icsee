package myicsee.core

private const val SSRC_OFFSET = 8
private const val TIMESTAMP_OFFSET = 4

private const val RTP_HEADER_BYTES = 12
private const val RTP_VERSION = 2
private const val RTP_VERSION_SHIFT = 6
private const val RTP_EXTENSION = 0x10
private const val RTP_PADDING = 0x20
private const val RTP_MARKER = 0x80
private const val RTP_CSRC_MASK = 0x0f
private const val RTP_PAYLOAD_MASK = 0x7f
private const val RTP_WORD_BYTES = 4
private const val RTP_MAX_PACKET = 65535
private const val RTP_MAX_TIMESTAMP = 0xffffffffL
private const val BYTE_MASK = 0xff
private const val BYTE_SHIFT = 8
private const val NAL_HEADER_BYTES = 2
private const val NAL_MIN_BYTES = 3
private const val NAL_MAX_TYPE = 40
private const val NAL_AGGREGATION = 48
private const val NAL_FRAGMENT = 49
private const val NAL_TYPE_MASK = 0x3f
private const val NAL_FORBIDDEN_LAYER_MASK = 0x81
private const val NAL_LAYER_MASK = 0xf8
private const val NAL_TEMPORAL_MASK = 7
private const val FU_START = 0x80
private const val FU_END = 0x40
private const val FU_HEADER_BYTES = 3
private const val MAX_NALS = 256
private const val START_CODE_BYTES = 4
private const val SPARE_CAPACITY = 128 * 1024
private const val INITIAL_CAPACITY = 1024

private fun ByteArray.unsigned(index: Int): Int = this[index].toInt() and BYTE_MASK

private fun ByteArray.readU16(index: Int): Int = (unsigned(index) shl BYTE_SHIFT) or unsigned(index + 1)

private fun ByteArray.readU32(index: Int): Long =
    (0 until RTP_WORD_BYTES).fold(0L) { value, offset ->
        (value shl BYTE_SHIFT) or unsigned(index + offset).toLong()
    }

class HevcRtpPacket(
    val sequence: Int,
    val timestamp: Long,
    val marker: Boolean,
    val payload: ByteArray,
) {
    companion object {
        fun parse(
            bytes: ByteArray,
            payloadType: Int,
            ssrc: Long,
        ): HevcRtpPacket? {
            if (!validHeader(bytes, payloadType, ssrc)) return null
            val start = payloadStart(bytes) ?: return null
            val end = payloadEnd(bytes) ?: return null
            return if (end - start < NAL_HEADER_BYTES) {
                null
            } else {
                HevcRtpPacket(
                    bytes.readU16(2),
                    bytes.readU32(TIMESTAMP_OFFSET),
                    bytes.unsigned(1) and RTP_MARKER != 0,
                    bytes.copyOfRange(start, end),
                )
            }
        }

        private fun validHeader(
            bytes: ByteArray,
            payloadType: Int,
            ssrc: Long,
        ): Boolean {
            val validSize = bytes.size in (RTP_HEADER_BYTES + NAL_HEADER_BYTES)..RTP_MAX_PACKET
            val validIdentity = payloadType in 0..RTP_PAYLOAD_MASK && ssrc in 0..RTP_MAX_TIMESTAMP
            if (!validSize || !validIdentity) return false
            return bytes.unsigned(0) ushr RTP_VERSION_SHIFT == RTP_VERSION &&
                bytes.unsigned(1) and RTP_PAYLOAD_MASK == payloadType &&
                bytes.readU32(SSRC_OFFSET) == ssrc
        }

        private fun payloadStart(bytes: ByteArray): Int? {
            val flags = bytes.unsigned(0)
            val start = RTP_HEADER_BYTES + RTP_WORD_BYTES * (flags and RTP_CSRC_MASK)
            return when {
                start > bytes.size -> null
                flags and RTP_EXTENSION == 0 -> start
                start + RTP_WORD_BYTES > bytes.size -> null
                else -> start + RTP_WORD_BYTES + RTP_WORD_BYTES * bytes.readU16(start + 2)
            }
        }

        private fun payloadEnd(bytes: ByteArray): Int? {
            if (bytes.unsigned(0) and RTP_PADDING == 0) return bytes.size
            val padding = bytes.unsigned(bytes.lastIndex)
            return if (padding == 0) null else bytes.size - padding
        }
    }
}

class HevcAccessUnit(
    val timestamp: Long,
    val nals: List<ByteArray>,
    val discontinuity: Boolean,
)

/** RFC 7798 single-layer, DONL disabled, ordered RTP over TCP. One assembler per SSRC. */
class HevcRtpAssembler {
    private var next: Int? = null
    private var timestamp: Long? = null
    private var dropped: Long? = null
    private var completed: Long? = null
    private var discontinuity = false
    private val nals = mutableListOf<ByteArray>()
    private var total = 0
    private var fragment: FragmentBuffer? = null
    private var spareFragment: FragmentBuffer? = null
    private var header = -1
    internal val retainedFragmentCapacity get() = spareFragment?.capacity ?: 0

    private fun recycleFragment() {
        val current = fragment
        fragment = null
        header = -1
        if (current != null && current.capacity <= SPARE_CAPACITY) {
            current.reset()
            spareFragment = current
        }
    }

    private fun clear() {
        nals.clear()
        total = 0
        recycleFragment()
        timestamp = null
    }

    /** One active buffer and at most one small spare; emitted NALs own exact-sized arrays. */
    private class FragmentBuffer {
        private var bytes = ByteArray(INITIAL_CAPACITY)
        var size = 0
            private set
        val capacity get() = bytes.size

        fun reset() {
            size = 0
        }

        fun start(
            first: Int,
            second: Int,
        ) {
            bytes[0] = first.toByte()
            bytes[1] = second.toByte()
            size = NAL_HEADER_BYTES
        }

        fun append(
            source: ByteArray,
            offset: Int,
        ) {
            val length = source.size - offset
            require(length <= LIMIT - size)
            val needed = size + length
            if (needed > bytes.size) {
                bytes = bytes.copyOf(maxOf(needed, bytes.size * 2).coerceAtMost(LIMIT))
            }
            source.copyInto(bytes, size, offset)
            size = needed
        }

        fun snapshot(): ByteArray = bytes.copyOf(size)
    }

    private fun reject(ts: Long): HevcAccessUnit? {
        clear()
        dropped = ts
        discontinuity = true
        return null
    }

    private fun add(nal: ByteArray) {
        require(valid(nal) && type(nal) <= NAL_MAX_TYPE)
        require(nals.size < MAX_NALS && nal.size + START_CODE_BYTES <= LIMIT - total)
        nals.add(nal)
        total += nal.size + START_CODE_BYTES
    }

    private fun continuous(sequence: Int): Boolean {
        val expected = next
        next = (sequence + 1) and RTP_MAX_PACKET
        return expected == null || expected == sequence
    }

    private fun begin(ts: Long) {
        if (timestamp != null && timestamp != ts) {
            clear()
            discontinuity = true
        }
        dropped = null
        timestamp = ts
    }

    private fun appendFragment(nal: ByteArray) {
        require(nal.size > FU_HEADER_BYTES)
        val flags = nal.unsigned(2)
        val start = flags and FU_START != 0
        val end = flags and FU_END != 0
        val kind = flags and NAL_TYPE_MASK
        require(kind <= NAL_MAX_TYPE && !(start && end))
        val first = (nal.unsigned(0) and NAL_FORBIDDEN_LAYER_MASK) or (kind shl 1)
        val second = nal.unsigned(1)
        val packedHeader = (first shl BYTE_SHIFT) or second
        if (start) {
            require(fragment == null)
            header = packedHeader
            fragment = (spareFragment ?: FragmentBuffer()).also { it.start(first, second) }
            spareFragment = null
        }
        val current = requireNotNull(fragment)
        require(header == packedHeader && nal.size - FU_HEADER_BYTES <= LIMIT - total - START_CODE_BYTES - current.size)
        current.append(nal, FU_HEADER_BYTES)
        if (end) {
            add(current.snapshot())
            recycleFragment()
        }
    }

    private fun acceptPayload(nal: ByteArray) {
        when (val kind = type(nal)) {
            in 0..NAL_MAX_TYPE -> {
                require(fragment == null)
                add(nal.copyOf())
            }
            NAL_AGGREGATION -> {
                require(fragment == null)
                aggregate(nal, ::add)
            }
            NAL_FRAGMENT -> appendFragment(nal)
            else -> throw IllegalArgumentException("Unsupported NAL type $kind")
        }
    }

    private fun complete(ts: Long): HevcAccessUnit {
        require(fragment == null && nals.isNotEmpty())
        val result = HevcAccessUnit(ts, nals.toList(), discontinuity)
        clear()
        completed = ts
        discontinuity = false
        return result
    }

    fun accept(p: HevcRtpPacket): HevcAccessUnit? {
        if (p.sequence !in 0..RTP_MAX_PACKET || p.timestamp !in 0..RTP_MAX_TIMESTAMP) return reject(p.timestamp)
        if (!continuous(p.sequence)) return reject(p.timestamp)
        if (dropped == p.timestamp || completed == p.timestamp) return null
        begin(p.timestamp)
        val nal = p.payload
        if (nal.size !in NAL_MIN_BYTES..RTP_MAX_PACKET || !valid(nal)) return reject(p.timestamp)
        return try {
            acceptPayload(nal)
            if (p.marker) complete(p.timestamp) else null
        } catch (_: IllegalArgumentException) {
            reject(p.timestamp)
        }
    }

    companion object {
        const val LIMIT = 2 * 1024 * 1024
    }
}

private fun valid(nal: ByteArray): Boolean =
    nal.size >= NAL_MIN_BYTES &&
        nal.unsigned(0) and NAL_FORBIDDEN_LAYER_MASK == 0 &&
        nal.unsigned(1) and NAL_LAYER_MASK == 0 &&
        nal.unsigned(1) and NAL_TEMPORAL_MASK != 0

private fun type(nal: ByteArray): Int = (nal.unsigned(0) ushr 1) and NAL_TYPE_MASK

private inline fun aggregate(
    nal: ByteArray,
    add: (ByteArray) -> Unit,
) {
    var index = NAL_HEADER_BYTES
    var count = 0
    while (index < nal.size) {
        require(index + NAL_HEADER_BYTES <= nal.size)
        val length = nal.readU16(index)
        index += NAL_HEADER_BYTES
        require(length >= NAL_MIN_BYTES && length <= nal.size - index)
        add(nal.copyOfRange(index, index + length))
        index += length
        count++
    }
    require(count >= 2)
}
