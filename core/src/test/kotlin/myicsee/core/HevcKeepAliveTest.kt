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
            response(2, "Session: x;timeout=4\r\nTransport: RTP/AVP/TCP;unicast;interleaved=0-1;ssrc=00000007\r\n") +
            response(3) +
            packet(1, 100, 32) + packet(2, 200, 33) + packet(3, 300, 34) + packet(4, 400, 19)
    val end = packet(5, 500, 1)
    val out = ByteArrayOutputStream()
    var now = 0L
    val pump =
        HevcRtspPump(
            origin,
            RtspLogin("", "", LoginGate { 0L }),
            ByteArrayInputStream(
                start + end + response(4, "Session: x\r\n") + response(5),
            ),
            out,
            { true },
        )
    check(pump.runTimed(2, null, { now }) { now = 2000 } == 2)
    val written = out.toString("US-ASCII")
    check(written.contains("GET_PARAMETER $origin RTSP/1.0\r\nCSeq: 4\r\nContent-Length: 0\r\nSession: x"))
    check(written.contains("TEARDOWN $origin RTSP/1.0\r\nCSeq: 5"))
    now = 0
    val wrong =
        HevcRtspPump(
            origin,
            RtspLogin("", "", LoginGate { 0L }),
            ByteArrayInputStream(
                start + response(4, "Session: other\r\n"),
            ),
            ByteArrayOutputStream(),
            { true },
        )
    check(runCatching { wrong.runTimed(2, null, { now }) { now = 2000 } }.isFailure)
    println("HEVC keepalive interleaving fixtures passed")
}
