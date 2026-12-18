package myicsee.core

import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.time.LocalDateTime

private const val BYTE_MASK = 255
private const val HEADER_BYTES = 20
private const val LAST_CHANNEL = 63
private const val MAX_CLIP_SECONDS = 60
private const val MAX_PATH = 4096
private const val MAX_RECORD_SECONDS = 172800
private const val MAX_SEQUENCE = 4
private const val MIN_CONTROL = 4
private const val WORD_MASK = 65535

/** Dedicated classic DVRIP archive transport; binary media is never parsed as JSON. */
object ArchivePlaybackWire {
    const val CLAIM = 1424
    const val CLAIM_REPLY = 1425
    const val CONTROL = 1420
    const val CONTROL_REPLY = 1421
    const val MEDIA = 1422
    const val END = 1423
    const val MAX_MEDIA = 2 * 1024 * 1024
    const val MAX_CONTROL = 32768
    const val MAX_TOTAL = 64L * 1024 * 1024

    data class Frame(
        val id: Int,
        val sequence: Int,
        val payload: ByteArray,
    )

    @JvmStatic fun read(
        input: InputStream,
        sid: Int,
    ): Frame {
        require(sid != 0)
        val stream = DataInputStream(input)
        val header = ByteArray(HEADER_BYTES)
        stream.readFully(header)
        val b = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val sequence = sequence(b, sid)
        val id = b.short.toInt() and WORD_MASK
        val length = b.int
        if (id !in setOf(CLAIM_REPLY, CONTROL_REPLY, MEDIA, END) ||
            length < 0 ||
            length > (if (id == MEDIA) MAX_MEDIA else MAX_CONTROL)
        ) {
            throw IOException("Archive frame size or message")
        }
        val body = ByteArray(length)
        stream.readFully(body)
        return Frame(id, sequence, body)
    }

    private fun sequence(
        b: ByteBuffer,
        sid: Int,
    ): Int {
        val magic = b.get().toInt() and BYTE_MASK
        val type = b.get().toInt() and BYTE_MASK
        val invalidType = magic != BYTE_MASK || type !in 0..1
        if (invalidType || b.short.toInt() != 0 || b.int != sid) {
            throw IOException(
                "Archive frame header",
            )
        }
        val sequence = b.int
        if (b.short.toInt() != 0) throw IOException("Archive frame flags")
        return sequence
    }

    @JvmStatic fun command(
        sid: Int,
        seq: Int,
        id: Int,
        json: String,
    ): ByteArray {
        require(sid != 0 && seq in 1..MAX_SEQUENCE && id in setOf(CLAIM, CONTROL))
        val body = (json + "\n\u0000").toByteArray(Charsets.UTF_8)
        require(body.size in MIN_CONTROL..MAX_CONTROL && json.startsWith("{") && json.endsWith("}"))
        return ByteBuffer
            .allocate(
                HEADER_BYTES + body.size,
            ).order(
                ByteOrder.LITTLE_ENDIAN,
            ).put(
                255.toByte(),
            ).put(
                1,
            ).putShort(0)
            .putInt(sid)
            .putInt(seq)
            .putShort(0)
            .putShort(id.toShort())
            .putInt(body.size)
            .put(body)
            .array()
    }

    @JvmStatic fun validInterval(
        name: String,
        channel: Int,
        begin: LocalDateTime,
        end: LocalDateTime,
        interval: ArchiveNavigation.Interval,
    ): Boolean =
        name.isNotBlank() &&
            name.length <= MAX_PATH &&
            name.none { it.isISOControl() } &&
            ".." !in name.replace('\\', '/').split('/') &&
            channel in 0..LAST_CHANNEL &&
            end > begin &&
            Duration.between(begin, end).seconds <= MAX_RECORD_SECONDS &&
            interval.start >= begin &&
            interval.end <= end &&
            interval.end > interval.start &&
            Duration.between(interval.start, interval.end) <= Duration.ofSeconds(MAX_CLIP_SECONDS.toLong())
}
