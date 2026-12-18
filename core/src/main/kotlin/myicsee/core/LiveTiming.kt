package myicsee.core

private const val AUDIO_TICK_US = 125L
private const val AUDIO_WINDOW = 240000L
private const val BITS_PER_BYTE = 8
private const val BYTE_MASK = 255
private const val KEEP_ALIVE_MS = 15000L
private const val MAX_CLOCK_GAP_S = 10L
private const val MAX_OFFSET_US = 10000000L
private const val MAX_PACKET = 65535
private const val MAX_REPORTS = 64
private const val MAX_TIMEOUT_S = 3600
private const val MICROS_PER_S = 1000000L
private const val MILLIS_PER_S = 1000L
private const val NTP_FRACTION_OFFSET = 12
private const val NTP_FRACTION_SCALE = 0x100000000L
private const val NTP_SECONDS_OFFSET = 8
private const val PADDING_FLAG = 32
private const val REPORT_BLOCK_BYTES = 24
private const val REPORT_COUNT_MASK = 31
private const val REPORT_HEADER_BYTES = 28
private const val RESPONSE_MS = 2500L
private const val RTP_TIME_OFFSET = 16
private const val SENDER_REPORT = 200
private const val SERIAL_MIDPOINT = 0x80000000L
private const val UINT32_MASK = 0xffffffffL
private const val VERSION_SHIFT = 6
private const val VIDEO_CLOCK = 90000L
private const val VIDEO_WINDOW = 2700000L
private const val WORD_BYTES = 4
private const val WORD_LAST = 3

/** RTCP SR timing fields only. Other compound members are checked for framing, not interpreted. */
class RtcpSenderReport private constructor(
    val ssrc: Long,
    val seconds: Long,
    val fraction: Long,
    val rtp: Long,
) {
    companion object {
        fun parse(
            bytes: ByteArray,
            expectedSsrc: Long,
        ): RtcpSenderReport? {
            if (bytes.size !in REPORT_HEADER_BYTES..MAX_PACKET || expectedSsrc !in 0..UINT32_MASK) return null
            return CompoundReport(bytes, expectedSsrc).read()
        }

        private class CompoundReport(
            val bytes: ByteArray,
            val expectedSsrc: Long,
        ) {
            fun u(i: Int) = bytes[i].toInt() and BYTE_MASK

            fun u32(i: Int) = (0..WORD_LAST).fold(0L) { n, j -> (n shl BITS_PER_BYTE) or u(i + j).toLong() }

            var pos = 0
            var count = 0
            var found: RtcpSenderReport? = null

            fun read(): RtcpSenderReport? {
                while (pos < bytes.size) {
                    val size = packetSize() ?: return null
                    pos += size
                }
                return found
            }

            private fun packetSize(): Int? {
                if (bytes.size - pos < WORD_BYTES ||
                    ++count > MAX_REPORTS ||
                    u(pos) ushr VERSION_SHIFT != 2
                ) {
                    return null
                }
                val size = WORD_BYTES * (1 + ((u(pos + 2) shl BITS_PER_BYTE) or u(pos + WORD_LAST)))
                val body = payloadSize(size) ?: return null
                return size.takeIf { u(pos + 1) != SENDER_REPORT || acceptReport(body) }
            }

            private fun payloadSize(size: Int): Int? {
                if (size > bytes.size - pos) return null
                val padded = u(pos) and PADDING_FLAG != 0
                val padding = if (padded) u(pos + size - 1) else 0
                if (padded && (pos + size != bytes.size || padding !in 1..size - WORD_BYTES)) return null
                return size - padding
            }

            private fun acceptReport(body: Int): Boolean {
                if (body != REPORT_HEADER_BYTES + REPORT_BLOCK_BYTES * (u(pos) and REPORT_COUNT_MASK)) return false
                val source = u32(pos + WORD_BYTES)
                return when {
                    source != expectedSsrc -> true
                    found != null -> false
                    else -> {
                        found =
                            RtcpSenderReport(
                                source,
                                u32(pos + NTP_SECONDS_OFFSET),
                                u32(pos + NTP_FRACTION_OFFSET),
                                u32(
                                    pos + RTP_TIME_OFFSET,
                                ),
                            )
                        true
                    }
                }
            }
        }
    }
}

/** Capture-time difference only: no wall clock, playout scheduling or trust in sender time. */
object RtcpAvClock {
    private fun delta(
        a: Long,
        b: Long,
    ) = ((a - b + SERIAL_MIDPOINT) and UINT32_MASK) - SERIAL_MIDPOINT

    fun audioMinusVideoUs(
        video: RtcpSenderReport,
        audio: RtcpSenderReport,
        videoRtp: Long,
        audioRtp: Long,
    ): Long? {
        if (videoRtp !in 0..UINT32_MASK || audioRtp !in 0..UINT32_MASK) return null
        val seconds = delta(audio.seconds, video.seconds)
        val v = delta(videoRtp, video.rtp)
        val a = delta(audioRtp, audio.rtp)
        if (seconds !in -MAX_CLOCK_GAP_S..MAX_CLOCK_GAP_S ||
            v !in -VIDEO_WINDOW..VIDEO_WINDOW ||
            a !in -AUDIO_WINDOW..AUDIO_WINDOW
        ) {
            return null
        }
        val offset =
            seconds * MICROS_PER_S + (audio.fraction - video.fraction) * MICROS_PER_S / NTP_FRACTION_SCALE +
                a * AUDIO_TICK_US -
                v * MICROS_PER_S / VIDEO_CLOCK
        return offset.takeIf { it in -MAX_OFFSET_US..MAX_OFFSET_US }
    }
}

enum class KeepAliveAction { WAIT, SEND, EXPIRED }

/** One outstanding keepalive. All times are monotonic milliseconds, supplied by owner. */
class RtspKeepAlive(
    timeoutSeconds: Int,
    startedMs: Long,
) {
    init {
        require(timeoutSeconds in 1..MAX_TIMEOUT_S && startedMs >= 0)
    }

    private val timeout = timeoutSeconds * MILLIS_PER_S
    private val interval = minOf(KEEP_ALIVE_MS, timeout / 2)
    private val responseTimeout = minOf(RESPONSE_MS, timeout / 2)
    private var lastRequest = startedMs
    private var pending: Long? = null
    private var expired = false

    fun action(now: Long): KeepAliveAction {
        val sessionExpired = expired || now < lastRequest || now - lastRequest >= timeout
        val responseExpired = pending?.let { now < it || now - it >= responseTimeout } == true
        if (sessionExpired || responseExpired) {
            expired = true
            return KeepAliveAction.EXPIRED
        }
        return if (pending == null && now - lastRequest >= interval) KeepAliveAction.SEND else KeepAliveAction.WAIT
    }

    fun sent(now: Long) {
        check(action(now) == KeepAliveAction.SEND)
        pending = now
    }

    fun acknowledge(now: Long): Boolean {
        val at = pending ?: return false
        if (action(now) == KeepAliveAction.EXPIRED) return false
        pending = null
        lastRequest = at
        return true
    }
}
