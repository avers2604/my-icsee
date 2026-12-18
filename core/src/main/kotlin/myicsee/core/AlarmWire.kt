package myicsee.core
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val BYTE_MASK = 255
private const val HEADER_END = 19
private const val HEADER_SIZE = 20
private const val MAX_JSON_BYTES = 32768
private const val WORD_MASK = 65535

/** Classic DVRIP alarm frames. Idle timeout before the first byte is safe; partial reads abort. */
object AlarmWire {
    const val SUBSCRIBE = 1500
    const val SUBSCRIBE_REPLY = 1501
    const val EVENT = 1504
    const val HEARTBEAT = 1006
    const val HEARTBEAT_REPLY = 1007

    data class Frame(
        val id: Int,
        val sequence: Int,
        val body: ByteArray,
    )

    @JvmStatic fun read(
        input: InputStream,
        sid: Int,
    ): Frame? {
        require(sid != 0)
        val stream = DataInputStream(input)
        val first =
            try {
                stream.read()
            } catch (_: SocketTimeoutException) {
                return null
            }
        if (first != BYTE_MASK) throw IOException("Alarm frame magic or EOF")
        val header = ByteArray(HEADER_SIZE)
        header[0] = first.toByte()
        stream.readFully(header, 1, HEADER_END)
        val b = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val sequence = sequence(b, sid)
        val id = b.short.toInt() and WORD_MASK
        val length = b.int
        if (id !in setOf(SUBSCRIBE_REPLY, EVENT, HEARTBEAT_REPLY) ||
            length !in 2..MAX_JSON_BYTES
        ) {
            throw IOException("Alarm frame bounds")
        }
        val body = ByteArray(length)
        stream.readFully(body)
        return Frame(id, sequence, body)
    }

    private fun sequence(
        b: ByteBuffer,
        sid: Int,
    ): Int {
        b.get()
        if ((b.get().toInt() and BYTE_MASK) !in 0..1 || b.short.toInt() != 0 || b.int != sid) {
            throw IOException(
                "Alarm session header",
            )
        }
        val sequence = b.int
        if (b.short.toInt() != 0) throw IOException("Alarm flags")
        return sequence
    }
}
