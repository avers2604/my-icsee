package myicsee.core

fun main() {
    val packet = byteArrayOf(0, 0, 1, 0xfa.toByte(), 14, 2, 1, 0, 7)
    lateinit var parser: XmArchiveDemuxer
    var calls = 0
    parser = XmArchiveDemuxer {
        calls++
        if (calls == 1) {
            check(runCatching { parser.feed(byteArrayOf()) }.exceptionOrNull() is IllegalStateException)
        }
        check((it as XmArchiveUnit.Alaw).bytes.contentEquals(byteArrayOf(7)))
    }
    parser.feed(packet + packet)
    parser.finish()
    check(calls == 2 && parser.bufferedBytes == 0)
    parser.feed(packet)
    check(calls == 3)
    lateinit var stopping: XmArchiveDemuxer
    var stoppedCalls = 0
    stopping = XmArchiveDemuxer {
        stoppedCalls++
        stopping.stop()
        stopping.feed(packet)
    }
    stopping.feed(packet + packet)
    stopping.finish()
    check(stoppedCalls == 1 && stopping.retainedBufferCapacity == 0)
    println("XM callback lifecycle: nested feed rejected, stop and subsequent feed safe")
}
