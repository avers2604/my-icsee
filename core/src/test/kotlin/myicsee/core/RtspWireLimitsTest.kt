package myicsee.core

import java.io.ByteArrayInputStream
import java.io.IOException

fun main() {
    fun response(headers: String, body: ByteArray = byteArrayOf()) =
        ("RTSP/1.0 200 OK\r\nCSeq: 1\r\n" + headers + "\r\n").toByteArray() + body
    fun reader(raw: ByteArray) = RtspWireReader(object : ByteArrayInputStream(raw) {
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, minOf(len, 7))
    }, setOf(0, 1))
    fun denied(raw: ByteArray) {
        try {
            reader(raw).read()
            error("Expected invalid framing")
        } catch (_: IOException) {
            // Expected protocol rejection.
        }
    }
    val fortySeven = (1..47).joinToString("") { "X-$it: a\r\n" }
    check((reader(response(fortySeven)).read() as RtspWire.Response).headers.size == 48)
    denied(response(fortySeven + "X-48: a\r\n"))
    check(reader(response("X:" + "a".repeat(2046) + "\r\n")).read() is RtspWire.Response)
    denied(response("X:" + "a".repeat(2047) + "\r\n"))
    val longHeaders = (1..7).joinToString("") { "X$it:" + "a".repeat(2045) + "\r\n" }
    val tail = "X8:" + "a".repeat(2018) + "\r\n"
    check("CSeq: 1\r\n".length + longHeaders.length + tail.length + 2 == 16384)
    check(reader(response(longHeaders + tail)).read() is RtspWire.Response)
    denied(response(longHeaders + tail.replace("\r\n", "a\r\n")))
    val body = ByteArray(65536) { (it and 255).toByte() }
    val packet = byteArrayOf(36, 1, 0xff.toByte(), 0xff.toByte()) + body.copyOf(65535)
    val combined = reader(response("Content-Length: 65536\r\n", body) + packet)
    check((combined.read() as RtspWire.Response).body.contentEquals(body))
    val media = combined.read() as RtspWire.Packet
    check(media.channel == 1 && media.bytes.contentEquals(body.copyOf(65535)))
    check(combined.read() == null)
    denied(response("Content-Length: 65537\r\n"))
    denied(response("Content-Length: 65536\r\n", body.copyOf(65535)))
    denied(packet.copyOf(packet.size - 1))
    denied(byteArrayOf(36, 0, 0, 0))
    denied(response("cseq: 1\r\n"))
    denied(response("Content-Encoding: gzip\r\n"))
    denied(response("Transfer-Encoding: chunked\r\n"))
    val channels = mutableSetOf(0)
    val snapshot = RtspWireReader(ByteArrayInputStream(byteArrayOf(36, 0, 0, 1, 7)), channels)
    channels.clear()
    check((snapshot.read() as RtspWire.Packet).bytes.single() == 7.toByte())
    println("RTSP wire boundary fixtures passed")
}
