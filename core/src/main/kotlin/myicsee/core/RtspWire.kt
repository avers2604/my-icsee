package myicsee.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale

private const val ASCII_SPACE = 32
private const val BITS_PER_BYTE = 8
private const val BYTE_MASK = 255
private const val LAST_VISIBLE = 126
private const val MAX_CHANNELS = 4
private const val OK = 200

sealed class RtspWire {
    class Response(
        val status: Int,
        val cseq: Int,
        val headers: Map<String, String>,
        val body: ByteArray,
    ) : RtspWire() {
        fun accepts(expected: Int) = status == OK && expected > 0 && cseq == expected
    }

    class Packet(
        val channel: Int,
        val bytes: ByteArray,
    ) : RtspWire()
}

/** RTSP/1.0 response and interleaved RTP/RTCP framing. Owner closes socket on ANY error. */
class RtspWireReader(
    private val input: InputStream,
    channels: Set<Int>,
) {
    private companion object {
        const val MAX_LINE = 2048
        const val MAX_HEADER_BYTES = 16384
        const val MAX_HEADERS = 48
        const val MAX_BODY = 65536
        val STATUS = Regex("RTSP/1\\.0 ([1-5][0-9]{2})(?: .*)?")
        val HEADER_NAME = Regex("[a-z0-9-]+")
        val DECIMAL = Regex("[0-9]{1,10}")
    }

    private val allowed =
        channels.toSet().also {
            require(
                it.size <= MAX_CHANNELS && it.all { c -> c in 0..BYTE_MASK },
            )
        }

    private fun bad(): Nothing = throw IOException("Invalid RTSP framing")

    private fun octet(): Int = input.read().also { if (it < 0) bad() }

    private fun exact(size: Int): ByteArray =
        ByteArray(size).also { out ->
            var offset = 0
            while (offset < size) {
                val count = input.read(out, offset, size - offset)
                if (count <= 0) bad()
                offset += count
            }
        }

    private fun line(first: Int = octet()): String {
        val out = ByteArrayOutputStream()
        var ch = first
        while (ch != '\r'.code) {
            if (ch !in ASCII_SPACE..LAST_VISIBLE || out.size() >= MAX_LINE) bad()
            out.write(ch)
            ch = octet()
        }
        if (octet() != '\n'.code) bad()
        return out.toString("US-ASCII")
    }

    fun read(): RtspWire? {
        val first = input.read()
        if (first < 0) return null
        return if (first == '$'.code) readPacket() else readResponse(first)
    }

    private fun readPacket(): RtspWire.Packet {
        val channel = octet()
        val size = (octet() shl BITS_PER_BYTE) or octet()
        if (channel !in allowed || size == 0) bad()
        return RtspWire.Packet(channel, exact(size))
    }

    private fun readHeaders(): Map<String, String> {
        val headers = linkedMapOf<String, String>()
        var total = 0
        while (true) {
            val row = line()
            total += row.length + 2
            if (total > MAX_HEADER_BYTES) bad()
            if (row.isEmpty()) break
            if (headers.size >= MAX_HEADERS) bad()
            val colon = row.indexOf(':')
            if (colon <= 0) bad()
            val name = row.substring(0, colon).lowercase(Locale.ROOT)
            if (!HEADER_NAME.matches(name) || headers.containsKey(name)) bad()
            headers[name] = row.substring(colon + 1).trim()
        }
        if ("transfer-encoding" in headers || "content-encoding" in headers) bad()
        return headers.toMap()
    }

    private fun decimal(value: String): Int = value.takeIf(DECIMAL::matches)?.toIntOrNull() ?: bad()

    private fun readResponse(first: Int): RtspWire.Response {
        val status =
            STATUS
                .matchEntire(line(first))
                ?.groupValues
                ?.get(1)
                ?.toInt() ?: bad()
        val headers = readHeaders()
        val cseq = decimal(headers["cseq"] ?: bad())
        if (cseq <= 0) bad()
        val size = headers["content-length"]?.let(::decimal) ?: 0
        if (size !in 0..MAX_BODY) bad()
        return RtspWire.Response(status, cseq, headers, exact(size))
    }
}
