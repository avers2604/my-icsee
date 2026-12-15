package myicsee.core

import java.io.ByteArrayInputStream
import java.io.IOException

fun main() {
    fun reader(s: String) = RtspWireReader(ByteArrayInputStream(s.toByteArray(Charsets.ISO_8859_1)), setOf(0, 1))
    fun denied(block: () -> Unit) { try { block(); error("Expected rejection") } catch (_: IOException) {} }
    val wire = reader("RTSP/1.0 200 OK\r\nCSeq: 2\r\nContent-Length: 3\r\n\r\nabc\$\u0000\u0000\u0002xy")
    val response = wire.read() as RtspWire.Response
    check(response.cseq == 2 && response.body.decodeToString() == "abc" && response.accepts(2))
    check(!response.accepts(1))
    check((wire.read() as RtspWire.Packet).bytes.decodeToString() == "xy")
    check(wire.read() == null)
    denied { reader("\$\u0003\u0000\u0001x").read() }
    denied { reader("\$\u0000\u0000\u0003x").read() }
    denied { reader("RTSP/1.0 200 OK\r\nCSeq: 2\r\nContent-Length: 1\r\ncontent-length: 1\r\n\r\nx").read() }
    denied { reader("RTSP/1.0 200 OK\r\nCSeq: 2\r\nContent-Length: 65537\r\n\r\n").read() }
    denied { reader("RTSP/1.0 200 OK\nCSeq: 2\n\n").read() }
    denied { reader("RTSP/1.0 200 OK\r\nCSeq: 2\r\nTransfer-Encoding: chunked\r\n\r\n").read() }
    val auth = reader("RTSP/1.0 401 Unauthorized\r\nCSeq: 3\r\n\r\n").read() as RtspWire.Response
    check(!auth.accepts(3))
    val origin = "rtsp://192.168.1.20:554/live"
    val base = "$origin/"
    val sdp = "v=0\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 H265/90000\r\na=fmtp:96 sprop-max-don-diff=0\r\na=control:track1\r\nm=audio 0 RTP/AVP 8\r\na=control:track2\r\n"
    val tracks = HevcSdp.parse(origin, base, sdp.toByteArray())!!
    check(tracks.video.control == base+"track1" && tracks.video.payload == 96)
    check(tracks.audio?.codec == "PCMA" && tracks.audio?.clock == 8000)
    for (bad in listOf(sdp.replace("track1", "rtsp://192.168.1.21/live"), sdp.replace("track1", "rtsp://192.168.1.20:8554/live"), sdp.replace("diff=0", "diff=1"), sdp.replace("H265/90000", "H265/8000"), sdp.replace("track1", "//camera.local/a"), sdp.replace("track1", "../track1"), sdp.replace("track1", "track2"))) check(HevcSdp.parse(origin, base, bad.toByteArray()) == null)
    check(HevcSdp.parse(origin, "rtsp://other.local/", sdp.toByteArray()) == null)
    check(HevcSdp.parse("rtsp://192.168.1.20/../live", base, sdp.toByteArray()) == null)
    check(HevcSdp.parse(origin, "rtsp://192.168.1.20/../live/", sdp.toByteArray()) == null)
    val alias = sdp.replace("track2", "rtsp://192.168.1.20/live/track1")
    check(HevcSdp.parse(origin, base, alias.toByteArray()) == null)
    val clock = Rtp90kClock()
    check(clock.ptsUs(0xfffffff0L) == 0L)
    check(clock.ptsUs(0x00002318L) == 100000L)
    check(clock.ptsUs(0x00001184L) == 50000L)
    check(clock.ptsUs(0x10000000L) == null)
    check(clock.ptsUs(0x00004640L) == 200000L)
    println("RTSP/SDP/RTP clock checks passed")
}
