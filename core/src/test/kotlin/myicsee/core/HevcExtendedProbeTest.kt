package myicsee.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

fun main() {
    val origin = "rtsp://192.168.1.20/live/"
    val sdp = "v=0\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 H265/90000\r\na=control:track1\r\n"

    fun response(
        seq: Int,
        headers: String = "",
        body: String = "",
    ) = (
        "RTSP/1.0 200 OK\r\nCSeq: $seq\r\n" + headers +
            "Content-Length: " +
            body.length +
            "\r\n\r\n" +
            body
    ).toByteArray(Charsets.US_ASCII)

    fun packet(
        seq: Int,
        ts: Int,
        nal: Int,
    ): ByteArray {
        val raw =
            byteArrayOf(
                0x80.toByte(),
                0xe0.toByte(),
                0,
                seq.toByte(),
                0,
                0,
                (ts ushr 8).toByte(),
                ts.toByte(),
                0,
                0,
                0,
                7,
                (
                    nal *
                        2
                ).toByte(),
                1,
                7,
            )
        return byteArrayOf(36, 0, 0, raw.size.toByte()) + raw
    }
    val start =
        response(1, "Content-Type: application/sdp\r\n", sdp) +
            response(2, "Session: x;timeout=60\r\nTransport: RTP/AVP/TCP;unicast;interleaved=0-1;ssrc=00000007\r\n") +
            response(3) +
            packet(1, 100, 32) + packet(2, 200, 33) + packet(3, 300, 34) + packet(4, 400, 19)
    val media = ByteArrayOutputStream()
    media.write(start)
    repeat(7) { i ->
        media.write(response(4 + i, "Session: x\r\n"))
        media.write(packet(5 + i, 500 + 100 * i, 1))
    }
    media.write(response(11))
    val out = ByteArrayOutputStream()
    var now = 0L
    val pump =
        HevcRtspPump(
            origin,
            RtspLogin("", "", LoginGate { 0L }),
            ByteArrayInputStream(media.toByteArray()),
            out,
            { true },
        )
    check(pump.runLimited(RtspProbeLimits.extended(), null, { now }, null) { now += 15_000L } == 8)
    check(now == 120_000L)
    val written = out.toString("US-ASCII")
    check(Regex("GET_PARAMETER ").findAll(written).count() == 7)
    check(written.contains("TEARDOWN $origin RTSP/1.0\r\nCSeq: 11"))
    println("Extended HEVC simulated keepalive fixture passed")
}
