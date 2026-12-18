package myicsee.core
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDateTime

fun main() {
    fun frame(
        id: Int,
        seq: Int = 1,
        sid: Int = 7,
        body: ByteArray = byteArrayOf(1, 2),
        size: Int = body.size,
    ) = ByteBuffer
        .allocate(
            20 + body.size,
        ).order(
            ByteOrder.LITTLE_ENDIAN,
        ).put(
            255.toByte(),
        ).put(1)
        .putShort(0)
        .putInt(sid)
        .putInt(seq)
        .putShort(0)
        .putShort(id.toShort())
        .putInt(size)
        .put(body)
        .array()

    fun read(bytes: ByteArray) = ArchivePlaybackWire.read(ByteArrayInputStream(bytes), 7)

    fun rejects(block: () -> Unit) = check(runCatching(block).isFailure)
    val a = read(frame(1422))
    check(a.id == 1422 && a.sequence == 1 && a.payload.contentEquals(byteArrayOf(1, 2)))
    check(read(frame(1423, body = byteArrayOf())).payload.isEmpty())
    check(read(frame(1425)).id == 1425)
    rejects { read(frame(1422, sid = 8)) }
    rejects { read(frame(1432)) }
    rejects { read(frame(1422, size = Int.MAX_VALUE)) }
    rejects { read(frame(1422, size = -1)) }
    rejects { read(frame(1422).copyOf(21)) }
    rejects { read(frame(1422).apply { this[0] = 0 }) }
    val req = ArchivePlaybackWire.command(7, 2, 1424, "{}")
    check(
        ByteBuffer
            .wrap(req)
            .order(ByteOrder.LITTLE_ENDIAN)
            .getShort(14)
            .toInt() == 1424,
    )
    rejects { ArchivePlaybackWire.command(7, 2, 1040, "{}") }
    val begin = LocalDateTime.of(2026, 1, 1, 0, 0)
    check(
        ArchivePlaybackWire.validInterval(
            "/record/a.h264",
            0,
            begin,
            begin.plusMinutes(2),
            ArchiveNavigation.Interval(begin, begin.plusMinutes(1)),
        ),
    )
    check(
        !ArchivePlaybackWire.validInterval(
            "/record/../a",
            0,
            begin,
            begin.plusMinutes(2),
            ArchiveNavigation.Interval(begin, begin.plusMinutes(1)),
        ),
    )
    check(
        !ArchivePlaybackWire.validInterval(
            "/record/a",
            64,
            begin,
            begin.plusMinutes(2),
            ArchiveNavigation.Interval(begin, begin.plusMinutes(1)),
        ),
    )
    check(
        !ArchivePlaybackWire.validInterval(
            "/record/a",
            0,
            begin,
            begin.plusMinutes(2),
            ArchiveNavigation.Interval(begin, begin.plusSeconds(61)),
        ),
    )
    check(
        !ArchivePlaybackWire.validInterval(
            "/record/a",
            0,
            begin,
            begin.plusMinutes(2),
            ArchiveNavigation.Interval(begin.minusSeconds(1), begin.plusSeconds(1)),
        ),
    )
    println("Archive playback wire: 16 checks passed")
}
