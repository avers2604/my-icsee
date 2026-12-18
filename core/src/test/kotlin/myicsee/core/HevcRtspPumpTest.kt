package myicsee.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

fun main() {
    val origin = "rtsp://192.168.1.20:554/live"
    val sdp = "v=0\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 H265/90000\r\na=control:track1\r\n"

    fun response(
        seq: Int,
        headers: String = "",
        body: String = "",
        status: String = "200 OK",
    ) = ("RTSP/1.0 $status\r\nCSeq: $seq\r\n" + headers + "Content-Length: " + body.length + "\r\n\r\n" + body)
        .toByteArray(
            Charsets.US_ASCII,
        )

    fun rtp(
        seq: Int,
        ts: Int,
        nal: Int,
        ssrc: Int = 7,
    ): ByteArray {
        val raw =
            byteArrayOf(
                0x80.toByte(),
                0xe0.toByte(),
                (seq ushr 8).toByte(),
                seq.toByte(),
                (ts ushr 24).toByte(),
                (ts ushr 16).toByte(),
                (ts ushr 8).toByte(),
                ts.toByte(),
                0,
                0,
                0,
                ssrc.toByte(),
                (nal * 2).toByte(),
                1,
                7,
            )
        return byteArrayOf(36, 0, 0, raw.size.toByte()) + raw
    }

    fun handshake(body: String = sdp) =
        response(1, "Content-Type: application/sdp\r\nContent-Base: $origin/\r\n", body) +
            response(
                2,
                "Session: s123;timeout=60\r\nTransport: RTP/AVP/TCP;unicast;interleaved=0-1;ssrc=00000007\r\n",
            ) +
            response(3)
    val raw = handshake() + rtp(1, 100, 32) + rtp(2, 200, 33) + rtp(3, 300, 34) + rtp(4, 400, 19) + response(4)
    val output = ByteArrayOutputStream()
    val frames = mutableListOf<HevcTimedFrame>()
    val gate = LoginGate { 0L }
    val pump = HevcRtspPump(origin, RtspLogin("", "", gate), ByteArrayInputStream(raw), output, { true })
    check(pump.run(1) { frames.add(it) } == 1)
    check(frames.single().ptsUs == 0L && frames.single().unit.key && frames.single().unit.reconfigure)
    val written = output.toString("US-ASCII")
    check(
        written.contains("DESCRIBE $origin ") &&
            written.contains("SETUP $origin/track1 ") &&
            written.contains("PLAY $origin ") &&
            written.contains("TEARDOWN $origin "),
    )
    check(runCatching { pump.run(1) {} }.isFailure)
    check(gate.begin())
    gate.finish(LoginResult.SUCCESS)

    fun rejects(
        data: ByteArray,
        active: () -> Boolean = { true },
    ): String {
        val out = ByteArrayOutputStream()
        val p = HevcRtspPump(origin, RtspLogin("", "", LoginGate { 0L }), ByteArrayInputStream(data), out, active)
        try {
            p.run(1) { error("Unexpected frame") }
            error("Expected failure")
        } catch (_: IOException) {
        }
        return out.toString("US-ASCII")
    }
    check(!rejects(handshake(sdp.replace("track1", "rtsp://192.168.1.21/live"))).contains("SETUP"))
    check(!rejects(handshake() + rtp(1, 100, 19, 8)).contains("TEARDOWN"))
    check(rejects(raw) { false }.isEmpty())
    check(!rejects(handshake() + rtp(1, 100, 19)).contains("TEARDOWN"))
    val authGate = LoginGate { 0L }
    val challenge = response(1, "WWW-Authenticate: Basic realm=\"cam\"\r\n", status = "401 Unauthorized")
    val bad =
        HevcRtspPump(
            origin,
            RtspLogin("u", "p", authGate),
            ByteArrayInputStream(challenge),
            ByteArrayOutputStream(),
            { true },
        )
    check(runCatching { bad.run(1) {} }.exceptionOrNull() is IOException)
    check(!authGate.begin())
    println("HEVC RTSP pump fixtures passed")
}
