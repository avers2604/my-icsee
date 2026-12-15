package myicsee.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val FRAMES = 64
private const val SIZE = 65536
private const val WARMUP = 8
private const val SAMPLES = 21
private const val DATE = (28 shl 26) or (2 shl 22) or (29 shl 17)
@Volatile private var retained: XmArchiveUnit? = null

private fun fixtures(chunkSize: Int): List<ByteArray> {
    val bytes = ByteBuffer.allocate(FRAMES * SIZE + 16 + (FRAMES - 1) * 8).order(ByteOrder.LITTLE_ENDIAN)
    repeat(FRAMES) { i ->
        if (i == 0) {
            bytes.put(byteArrayOf(0, 0, 1, 0xfc.toByte(), 3, 25, 80, 45)).putInt(DATE)
        } else bytes.put(byteArrayOf(0, 0, 1, 0xfd.toByte()))
        bytes.putInt(SIZE)
        repeat(SIZE) { j -> bytes.put((i * 17 + j * 31).toByte()) }
    }
    val raw = bytes.array()
    return raw.indices.step(chunkSize).map { raw.copyOfRange(it, minOf(it + chunkSize, raw.size)) }
}

private fun expected(): Long = (0 until FRAMES).sumOf { i ->
    SIZE.toLong() + 640 + 360 + 25 + 3 + (i * 17 and 255) + ((i * 17 + (SIZE - 1) * 31) and 255) + if (i == 0) DATE.toLong() else 0L
}

private fun run(chunks: List<ByteArray>): Long {
    var count = 0
    var checksum = 0L
    val demux = XmArchiveDemuxer { unit ->
        check(unit is XmArchiveUnit.Video && unit.codec == "video/hevc" && unit.fps == 25 && unit.width == 640 && unit.height == 360)
        check(unit.bytes.size == SIZE && (unit.bytes.first().toInt() and 255) == (count * 17 and 255))
        check((unit.bytes.last().toInt() and 255) == ((count * 17 + (SIZE - 1) * 31) and 255))
        if (count == 0) check(unit.cameraTime == java.time.LocalDateTime.of(2028, 2, 29, 0, 0)) else check(unit.cameraTime == null)
        checksum += unit.bytes.size.toLong() + unit.width + unit.height + unit.fps + 3 +
            (unit.bytes.first().toInt() and 255) + (unit.bytes.last().toInt() and 255) + if (count == 0) DATE.toLong() else 0L
        count++
        retained = unit
    }
    chunks.forEach(demux::feed)
    demux.finish()
    check(count == FRAMES && demux.bufferedBytes == 0)
    return checksum
}

/** Synthetic host demux only: prebuilt chunks, no files, sockets, decoder or JNI in timing. */
fun main() {
    for (size in listOf(1024, 16384, 65536)) {
        val chunks = fixtures(size)
        val checksum = expected()
        repeat(WARMUP) { check(run(chunks) == checksum) }
        val times = LongArray(SAMPLES) {
            val start = System.nanoTime()
            val actual = run(chunks)
            val elapsed = System.nanoTime() - start
            check(actual == checksum && elapsed > 0)
            elapsed
        }
        println(listOf("kotlin", size, FRAMES, chunks.size, FRAMES * SIZE, checksum, times.joinToString(",")).joinToString("\t"))
    }
    retained = null
}
