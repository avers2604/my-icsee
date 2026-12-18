package myicsee.core
import java.time.LocalDateTime

fun main() {
    val start = LocalDateTime.of(2026, 12, 13, 10, 0)
    val end = start.plusSeconds(2)

    fun gate() = ArchiveExportGate(start, end)
    val g = gate()

    fun offer(
        time: LocalDateTime?,
        key: Boolean = false,
        codec: String = "video/avc",
        width: Int = 640,
        fps: Int = 25,
        changed: Boolean = false,
    ) = g.offer(time, key, ArchiveExportGate.Format(codec, width, 360, fps), changed)
    check(offer(start.minusSeconds(1), true) == ArchiveExportGate.Decision.Drop)
    check(offer(null, true) == ArchiveExportGate.Decision.Drop)
    check(offer(start, false) == ArchiveExportGate.Decision.Drop)
    check(offer(start, true) == ArchiveExportGate.Decision.Write(0))
    check(offer(null) == ArchiveExportGate.Decision.Write(40000))
    check(offer(null) == ArchiveExportGate.Decision.Write(80000))
    check(runCatching { offer(null, width = 1280) }.isFailure)
    check(runCatching { offer(null, fps = 30) }.isFailure)
    check(runCatching { offer(null, codec = "video/hevc") }.isFailure)
    check(runCatching { offer(null, changed = true) }.isFailure)
    check(runCatching { offer(start.minusSeconds(1)) }.isFailure)
    check(offer(end, true) == ArchiveExportGate.Decision.End)
    check(g.hasVideo)
    val h = gate()
    check(!h.hasVideo)
    check(
        h.offer(
            end,
            true,
            ArchiveExportGate.Format("video/avc", 640, 360, 25),
            false,
        ) == ArchiveExportGate.Decision.End,
    )
    check(!h.hasVideo)
    check(runCatching { ArchiveExportGate(start, start.plusSeconds(61)) }.isFailure)
    val limited = ArchiveExportGate(start, start.plusSeconds(1))
    repeat(25) { i ->
        check(
            limited.offer(
                if (i ==
                    0
                ) {
                    start
                } else {
                    null
                },
                i == 0,
                ArchiveExportGate.Format("video/avc", 640, 360, 25),
                false,
            ) ==
                ArchiveExportGate.Decision.Write(i * 40000L),
        )
    }
    check(
        limited.offer(
            null,
            false,
            ArchiveExportGate.Format("video/avc", 640, 360, 25),
            false,
        ) == ArchiveExportGate.Decision.End,
    )
    println("ArchiveExportGate: 18 groups of checks passed")
}
