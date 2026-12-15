package myicsee.core

/** Host-only borrowed view. Caller owns the array and must not mutate it while the view is used. */
internal class RtpPayloadView private constructor(
    val sequence: Int,
    val timestamp: Long,
    val marker: Boolean,
    private val raw: ByteArray,
    private val offset: Int,
    val size: Int
) {
    operator fun get(index: Int): Byte {
        if (index !in 0 until size) throw IndexOutOfBoundsException("RTP payload index")
        return raw[offset + index]
    }

    companion object {
        fun parse(raw: ByteArray, payloadType: Int, ssrc: Long): RtpPayloadView? {
            if (raw.size !in 14..65535 || payloadType !in 0..127 || ssrc !in 0..0xffffffffL) return null
            fun u(i: Int) = raw[i].toInt() and 255
            fun u32(i: Int) = (u(i).toLong() shl 24) or (u(i+1).toLong() shl 16) or
                (u(i+2).toLong() shl 8) or u(i+3).toLong()
            if (u(0) ushr 6 != 2 || u(1) and 127 != payloadType || u32(8) != ssrc) return null
            var start = 12 + 4 * (u(0) and 15)
            if (start > raw.size) return null
            if (u(0) and 16 != 0) {
                if (start + 4 > raw.size) return null
                start += 4 + 4 * ((u(start+2) shl 8) or u(start+3))
            }
            val padding = if (u(0) and 32 != 0) u(raw.lastIndex) else 0
            if (u(0) and 32 != 0 && padding == 0) return null
            val end = raw.size - padding
            if (end - start < 2) return null
            return RtpPayloadView((u(2) shl 8) or u(3), u32(4), u(1) and 128 != 0, raw, start, end-start)
        }
    }
}
