package myicsee.core

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDateTime
import kotlin.random.Random

/** Synthetic reference: compare feed boundaries, emitted data, and terminal errors. */
fun main(args: Array<String>) {
    require(args.size == 1)
    val output = File(args[0]); output.parentFile?.mkdirs()
    val rng = Random(1308)
    val digits = "0123456789abcdef"
    fun ByteArray.hex(): String = buildString(size * 2) {
        for (byte in this@hex) {
            val n = byte.toInt() and 255
            append(digits[n ushr 4]); append(digits[n and 15])
        }
    }
    fun packed(date: LocalDateTime): Long = ((date.year - 2000).toLong() shl 26) or
        (date.monthValue.toLong() shl 22) or (date.dayOfMonth.toLong() shl 17) or
        (date.hour.toLong() shl 12) or (date.minute.toLong() shl 6) or date.second.toLong()
    val time = packed(LocalDateTime.of(2028, 2, 29, 23, 59, 59)).toInt()
    fun key(data: ByteArray, codec: Int = 3, stamp: Int = time) = ByteBuffer.allocate(16 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        .put(byteArrayOf(0,0,1,0xfc.toByte(),codec.toByte(),25,80,45)).putInt(stamp).putInt(data.size).put(data).array()
    fun delta(data: ByteArray) = ByteBuffer.allocate(8 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        .put(byteArrayOf(0,0,1,0xfd.toByte())).putInt(data.size).put(data).array()
    fun small(marker: Int, kind: Int, data: ByteArray) = ByteBuffer.allocate(8 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        .put(byteArrayOf(0,0,1,marker.toByte(),kind.toByte(),2)).putShort(data.size.toShort()).put(data).array()
    fun serialize(unit: XmArchiveUnit): String = when (unit) {
        is XmArchiveUnit.Video -> "v,${if (unit.codec == "video/avc") 2 else 3},${unit.fps},${unit.width},${unit.height},${unit.cameraTime?.let(::packed) ?: -1},${unit.bytes.hex()}"
        is XmArchiveUnit.Alaw -> "a,${unit.bytes.hex()}"
        is XmArchiveUnit.Metadata -> "m,${unit.type},${unit.bytes.hex()}"
        XmArchiveUnit.UnsupportedAudio -> "u"
    }
    var streams = 0; var chunks = 0; var emitted = 0; var rejected = 0
    output.bufferedWriter().use { out ->
        fun stream(leading: Boolean, parts: List<ByteArray>) {
            streams++
            out.appendLine("reset\t${if (leading) 1 else 0}")
            val units = mutableListOf<XmArchiveUnit>()
            val parser = XmArchiveDemuxer(leading) { units.add(it) }
            for (part in parts) {
                chunks++
                units.clear()
                val before = part.copyOf()
                val ok = try { parser.feed(part); true } catch (_: IllegalArgumentException) { false } catch (_: IllegalStateException) { false }
                check(before.contentEquals(part))
                emitted += units.size
                val state = if (ok) "ok\t${parser.discardedPrefixBytes}\t${parser.bufferedBytes}" else "error\t-\t-"
                out.appendLine("feed\t${part.hex()}\t$state\t${units.joinToString(";") { serialize(it) }}")
                if (!ok) { rejected++; return }
            }
            val ok = try { parser.finish(); true } catch (_: IllegalArgumentException) { false }
            if (!ok) rejected++
            out.appendLine("finish\t${if (ok) "ok" else "error"}")
        }
        val valid = key(byteArrayOf(1,2,3)) + delta(byteArrayOf(4,5)) + small(0xfa,14,byteArrayOf(6,7)) +
            small(0xfa,15,byteArrayOf(8)) + small(0xf9,7,byteArrayOf(9,10)) + key(byteArrayOf(11),2)
        stream(false, listOf(valid))
        stream(false, valid.map { byteArrayOf(it) })
        stream(false, listOf(byteArrayOf(0) + valid))
        stream(true, (byteArrayOf(9,8,7) + valid).map { byteArrayOf(it) })
        stream(true, listOf(key(byteArrayOf(1), stamp = 0) + valid))
        stream(false, listOf(delta(byteArrayOf(1))))
        stream(false, listOf(key(byteArrayOf(1), codec = 4)))
        stream(false, listOf(key(byteArrayOf(1), stamp = 0)))
        stream(false, listOf(key(byteArrayOf())))
        stream(false, listOf(valid.copyOf(valid.size - 1)))
        stream(false, listOf(valid + byteArrayOf(9,8,7,6,5,4,3,2)))
        stream(true, listOf(byteArrayOf(9,8)))
        stream(false, listOf(byteArrayOf()))
        val max = key(ByteArray(XmArchiveDemuxer.MAX_UNIT_BYTES) { 7 })
        stream(false, listOf(max.copyOfRange(0, 1000000), max.copyOfRange(1000000, max.size)))
        stream(false, listOf(key(byteArrayOf(1)).apply { ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).putInt(12, XmArchiveDemuxer.MAX_UNIT_BYTES + 1) }))
        repeat(200) { n ->
            val leading = n % 2 == 0
            val data = when (n % 4) {
                0 -> byteArrayOf(9,8) + valid
                1 -> valid.copyOf(rng.nextInt(valid.size + 1))
                2 -> valid.copyOf().apply { repeat(3) { this[rng.nextInt(size)] = rng.nextInt(256).toByte() } }
                else -> valid + rng.nextBytes(rng.nextInt(0, 32))
            }
            val parts = mutableListOf<ByteArray>()
            var offset = 0
            while (offset < data.size) {
                val end = minOf(data.size, offset + rng.nextInt(1, 24))
                parts.add(data.copyOfRange(offset, end)); offset = end
            }
            stream(leading, parts)
        }
    }
    check(streams == 215 && chunks > 1000 && emitted > 0 && rejected > 0)
    check(output.length() <= 32L * 1024 * 1024)
    println("XM Kotlin reference: $streams streams, $chunks chunks, $emitted units, $rejected rejected")
}
