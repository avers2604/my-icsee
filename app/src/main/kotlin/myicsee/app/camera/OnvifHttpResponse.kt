package myicsee.app.camera

import myicsee.core.SnapshotPolicy
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/**
 * Bounded HTTP/1.x replies. Redirects, cookies, compression and HTTP authentication are never followed.
 * Reject malformed input at the point it is found, preserving the typed exceptions.
 */
@Suppress("ThrowsCount")
internal object OnvifHttpResponse {
    private const val MAX_STATUS = 512
    private const val MAX_HEADER = 2048
    private const val MAX_HEADERS = 48
    private const val MAX_TOTAL = 8192
    private const val MAX_CHUNKS = 256
    private const val MAX_CHUNK_LINE = 32
    private const val BUFFER_SIZE = 4096
    private const val CR = 13
    private const val LF = 10
    private const val FIRST_PRINTABLE = 32
    private const val LAST_PRINTABLE = 126
    private const val HEX = 16
    private val statusPattern = Regex("""HTTP/1\.[01] ([0-9]{3})( .*)?""")
    private val keyPattern = Regex("[a-z0-9-]+")
    private val lengthPattern = Regex("0{0,16}[0-9]{1,7}")
    private val sizePattern = Regex("0{0,8}[0-9a-fA-F]{1,5}")

    @JvmStatic
    @Throws(IOException::class)
    fun read(raw: InputStream) = read(raw, OnvifMediaCodec.MAX_XML, false)

    @JvmStatic
    @Throws(IOException::class)
    fun jpeg(raw: InputStream) = read(raw, SnapshotPolicy.MAX_BYTES, true)

    private fun read(
        raw: InputStream,
        maximum: Int,
        jpeg: Boolean,
    ): ByteArray {
        val input = BufferedInputStream(raw)
        val code = statusPattern.matchEntire(input.line(MAX_STATUS))?.groupValues?.get(1)
        if (code == "401" || code == "403") throw CameraAccessDenied()
        if (!jpeg && code in setOf("404", "405", "501")) throw OnvifFailure.Unsupported()
        if (code != "200" && (jpeg || code != "500")) throw IOException("SOAP HTTP status")
        val response = body(input, maximum, jpeg)
        if (code == "500") {
            OnvifMediaCodec.checkAccessFault(response)
            throw IOException("SOAP HTTP status")
        }
        return response
    }

    private fun InputStream.line(limit: Int): String {
        val result = StringBuilder()
        while (result.length <= limit) {
            val byte = read()
            if (byte == -1) throw EOFException()
            if (byte == CR) {
                if (read() != LF) throw IOException("HTTP line")
                return result.toString()
            }
            if (byte !in FIRST_PRINTABLE..LAST_PRINTABLE) throw IOException("HTTP header")
            result.append(byte.toChar())
        }
        throw IOException("HTTP bounds")
    }

    private fun InputStream.headers(): Map<String, String> {
        val result = mutableMapOf<String, String>()
        var total = 0
        repeat(MAX_HEADERS + 1) {
            val line = line(MAX_HEADER)
            total += line.length
            if (total > MAX_TOTAL) throw IOException("HTTP header bounds")
            if (line.isEmpty()) return result
            val key = line.substringBefore(':', "").lowercase()
            if (!keyPattern.matches(key)) throw IOException("HTTP header")
            if (result.put(key, line.substringAfter(':').trim()) != null) throw IOException("Duplicate HTTP header")
        }
        throw IOException("HTTP header bounds")
    }

    private fun body(
        input: InputStream,
        maximum: Int,
        jpeg: Boolean,
    ): ByteArray {
        val headers = input.headers()
        val encoding = headers["content-encoding"]
        if (encoding != null && !encoding.equals("identity", true)) throw IOException("Encoding denied")
        if (jpeg && !headers["content-type"].equals("image/jpeg", true)) throw IOException("JPEG content type required")
        val transfer = headers["transfer-encoding"]
        val length = headers["content-length"]
        val output = ByteArrayOutputStream()
        when {
            transfer != null -> {
                if (length != null || !transfer.equals("chunked", true)) throw IOException("Transfer denied")
                chunks(input, output, maximum)
            }
            length != null -> {
                if (!lengthPattern.matches(length)) throw IOException("Length")
                copy(input, output, length.toInt(), maximum)
            }
            else -> copyUntilEnd(input, output, maximum)
        }
        return output.toByteArray()
    }

    private fun chunks(
        input: InputStream,
        output: ByteArrayOutputStream,
        maximum: Int,
    ) {
        repeat(MAX_CHUNKS) {
            val line = input.line(MAX_CHUNK_LINE)
            if (!sizePattern.matches(line)) throw IOException("Chunk length")
            val size = line.toInt(HEX)
            if (size == 0) {
                if (input.line(MAX_HEADER).isNotEmpty()) throw IOException("Trailers denied")
                return
            }
            copy(input, output, size, maximum)
            if (input.line(0).isNotEmpty()) throw IOException("Chunk separator")
        }
        throw IOException("Chunk limit")
    }

    private fun copy(
        input: InputStream,
        output: ByteArrayOutputStream,
        size: Int,
        maximum: Int,
    ) {
        if (size < 0 || size > maximum - output.size()) throw IOException("HTTP body bounds")
        var remaining = size
        val buffer = ByteArray(minOf(BUFFER_SIZE, size))
        while (remaining > 0) {
            val n = input.read(buffer, 0, minOf(remaining, buffer.size))
            if (n <= 0) throw EOFException()
            output.write(buffer, 0, n)
            remaining -= n
        }
    }

    private fun copyUntilEnd(
        input: InputStream,
        output: ByteArrayOutputStream,
        maximum: Int,
    ) {
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return
            if (count == 0 || count > maximum - output.size()) throw IOException("Body limit")
            output.write(buffer, 0, count)
        }
    }
}
