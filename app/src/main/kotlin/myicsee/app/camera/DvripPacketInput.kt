package myicsee.app.camera

import okio.Buffer
import okio.source
import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/** Exact bounded reads from the existing caller-owned socket stream; no read-ahead. */
internal object DvripPacketInput {
    private const val MAX_BYTES = 32768

    @JvmStatic
    @Throws(IOException::class)
    fun readExact(
        raw: InputStream,
        count: Int,
    ): ByteArray {
        if (count !in 0..MAX_BYTES) throw IOException("DVRIP read length")
        // Do not call buffer() on the source: a temporary BufferedSource could
        // consume bytes of the next frame. The socket owner closes the stream.
        val source = raw.source()
        val buffer = Buffer()
        try {
            var remaining = count.toLong()
            while (remaining > 0) {
                val n = source.read(buffer, remaining)
                if (n == -1L) throw EOFException("DVRIP truncated frame")
                if (n <= 0L || n > remaining) throw IOException("DVRIP invalid read")
                remaining -= n
            }
            return buffer.readByteArray(count.toLong())
        } finally {
            buffer.clear()
        }
    }
}
