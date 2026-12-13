package myicsee.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDateTime

fun main() {
    val time = (26 shl 26) or (12 shl 22) or (13 shl 17) or (10 shl 12) or (30 shl 6) or 15
    fun key(codec: Int, bytes: ByteArray) = ByteBuffer.allocate(16 + bytes.size).order(ByteOrder.LITTLE_ENDIAN)
        .put(byteArrayOf(0,0,1,0xfc.toByte(),codec.toByte(),25,80,45)).putInt(time).putInt(bytes.size).put(bytes).array()
    fun delta(bytes: ByteArray) = ByteBuffer.allocate(8+bytes.size).order(ByteOrder.LITTLE_ENDIAN)
        .put(byteArrayOf(0,0,1,0xfd.toByte())).putInt(bytes.size).put(bytes).array()
    fun audio(bytes: ByteArray) = byteArrayOf(0,0,1,0xfa.toByte(),14,2,bytes.size.toByte(),0)+bytes
    val units = mutableListOf<XmArchiveUnit>()
    val parser = XmArchiveDemuxer { units.add(it) }
    val bytes = key(2, byteArrayOf(0,0,1,0x65))+delta(byteArrayOf(0,0,1,0x41))+audio(byteArrayOf(1,2,3))
    bytes.forEach { parser.feed(byteArrayOf(it)) }
    parser.finish()
    check(units.size == 3)
    val first = units[0] as XmArchiveUnit.Video
    check(first.codec == "video/avc" && first.width == 640 && first.height == 360 && first.fps == 25)
    check(first.cameraTime == LocalDateTime.of(2026,12,13,10,30,15))
    check((units[1] as XmArchiveUnit.Video).cameraTime == null)
    check((units[2] as XmArchiveUnit.Alaw).bytes.contentEquals(byteArrayOf(1,2,3)))
    val hevc = mutableListOf<XmArchiveUnit>()
    val h = XmArchiveDemuxer { hevc.add(it) }
    h.feed(byteArrayOf(0)+key(3, byteArrayOf(0,0,1,0x26,1))); h.finish()
    check((hevc.single() as XmArchiveUnit.Video).codec == "video/hevc")
    fun rejects(block: () -> Unit) = check(runCatching(block).isFailure)
    rejects { XmArchiveDemuxer {}.feed(delta(byteArrayOf(1))) }
    rejects { XmArchiveDemuxer {}.feed(key(4,byteArrayOf(1))) }
    rejects { XmArchiveDemuxer {}.feed(key(2,byteArrayOf())) }
    rejects { XmArchiveDemuxer {}.apply { feed(bytes.copyOf(bytes.size-1)); finish() } }
    rejects { XmArchiveDemuxer {}.feed(byteArrayOf(9,0,1,0xfd.toByte(),1,0,0,0,1)) }
    rejects { XmArchiveDemuxer {}.feed(ByteArray(2*1024*1024+1)) }
    println("XM archive demux checks passed (12)")
}
