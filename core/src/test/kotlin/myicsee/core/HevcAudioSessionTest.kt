package myicsee.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

fun main() {
    val origin = "rtsp://192.168.1.20:554/live"
    val sdp =
        "v=0\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 H265/90000\r\na=control:track1\r\n" +
            "m=audio 0 RTP/AVP 8\r\na=control:track2\r\n"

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
        channel: Int,
        pt: Int,
        seq: Int,
        ts: Int,
        ssrc: Int,
        vararg payload: Int,
    ): ByteArray {
        val raw =
            byteArrayOf(
                0x80.toByte(),
                (128 + pt).toByte(),
                0,
                seq.toByte(),
                0,
                0,
                (ts ushr 8).toByte(),
                ts.toByte(),
                0,
                0,
                0,
                ssrc.toByte(),
            ) +
                ByteArray(payload.size) { payload[it].toByte() }
        return byteArrayOf(36, channel.toByte(), 0, raw.size.toByte()) + raw
    }
    val describe = response(1, "Content-Type: application/sdp\r\nContent-Base: $origin/\r\n", sdp)
    val videoSetup = response(2, "Session: s123\r\nTransport: RTP/AVP/TCP;unicast;interleaved=0-1;ssrc=00000007\r\n")
    val audioSetup = response(3, "Session: s123\r\nTransport: RTP/AVP/TCP;unicast;interleaved=2-3;ssrc=00000009\r\n")
    val video =
        packet(
            0,
            96,
            1,
            100,
            7,
            64,
            1,
            7,
        ) + packet(0, 96, 2, 200, 7, 66, 1, 7) + packet(0, 96, 3, 300, 7, 68, 1, 7) + packet(0, 96, 4, 400, 7, 38, 1, 7)
    val delta = packet(0, 96, 5, 500, 7, 2, 1, 7)
    val raw =
        describe + videoSetup + audioSetup +
            response(
                4,
            ) + video + packet(2, 8, 1, 100, 9, 0xd5, 0x55) + delta + response(5)
    val out = ByteArrayOutputStream()
    val audio = mutableListOf<G711AudioFrame>()
    val pump = HevcRtspPump(origin, RtspLogin("", "", LoginGate { 0L }), ByteArrayInputStream(raw), out, { true })
    check(pump.run(2, { audio.add(it) }) {} == 2)
    check(audio.single().samples.contentEquals(shortArrayOf(8, -8)))
    check(out.toString("US-ASCII").contains("SETUP $origin/track2 RTSP/1.0"))
    val mutedOut = ByteArrayOutputStream()
    val muted =
        HevcRtspPump(
            origin,
            RtspLogin("", "", LoginGate { 0L }),
            ByteArrayInputStream(
                describe + videoSetup + response(3) + video + response(4),
            ),
            mutedOut,
            { true },
        )
    check(muted.run(1) {} == 1 && !mutedOut.toString("US-ASCII").contains("interleaved=2-3"))
    for (headers in listOf(
        mapOf("session" to "other", "transport" to "RTP/AVP/TCP;unicast;interleaved=2-3"),
        mapOf("session" to "s123", "transport" to "RTP/AVP/TCP;unicast;interleaved=0-1"),
    )) {
        val s = RtspSession(origin, "", "")
        s.describe()
        check(s.accept(200, 1, mapOf("content-type" to "application/sdp")) == RtspOutcome.OK)
        s.setup("$origin/track1")
        check(
            s.accept(200, 2, mapOf("session" to "s123", "transport" to "RTP/AVP/TCP;unicast;interleaved=0-1")) ==
                RtspOutcome.OK,
        )
        s.setupAudio("$origin/track2")
        check(s.accept(200, 3, headers) == RtspOutcome.FAILED)
    }
    println("HEVC optional audio session fixtures passed")
}
