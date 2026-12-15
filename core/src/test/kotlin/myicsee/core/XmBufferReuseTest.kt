package myicsee.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

fun main() {
    val payload = ByteArray(65536) { (it * 31).toByte() }
    val header = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        .put(byteArrayOf(0,0,1,0xfc.toByte(),3,25,80,45))
        .putInt((28 shl 26) or (2 shl 22) or (29 shl 17)).putInt(payload.size).array()
    val packet = header + payload
    val units = mutableListOf<XmArchiveUnit>()
    val parser = XmArchiveDemuxer { units.add(it) }
    var grows = 0
    var previous = 0
    for (offset in packet.indices.step(1024)) {
        parser.feed(packet.copyOfRange(offset, minOf(packet.size, offset + 1024)))
        val capacity = parser.retainedBufferCapacity
        check(capacity in parser.bufferedBytes..(XmArchiveDemuxer.MAX_UNIT_BYTES + 65536))
        if (capacity > previous) grows++
        previous = capacity
    }
    parser.finish()
    check(grows <= 6 && parser.bufferedBytes == 0 && parser.retainedBufferCapacity <= 131072)
    val first = (units.single() as XmArchiveUnit.Video).bytes
    check(first.contentEquals(payload))
    parser.feed(packet)
    check(first.contentEquals(payload) && units.size == 2)
    parser.stop()
    check(parser.retainedBufferCapacity == 0 && parser.bufferedBytes == 0)
    parser.feed(packet)
    check(units.size == 2)
    lateinit var stopping: XmArchiveDemuxer
    var calls = 0
    stopping = XmArchiveDemuxer { calls++; stopping.stop() }
    stopping.feed(packet + packet)
    check(calls == 1 && stopping.bufferedBytes == 0 && stopping.retainedBufferCapacity == 0)
    val large = ByteArray(XmArchiveDemuxer.MAX_UNIT_BYTES) { 7 }
    val largeHeader = header.copyOf().apply { ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).putInt(12, large.size) }
    val big = XmArchiveDemuxer { check((it as XmArchiveUnit.Video).bytes.contentEquals(large)) }
    big.feed(largeHeader)
    big.feed(large)
    big.finish()
    check(big.retainedBufferCapacity <= 131072)
    println("XM buffer reuse: $grows growth allocations; ownership, stop, and large-buffer trimming passed")
}
