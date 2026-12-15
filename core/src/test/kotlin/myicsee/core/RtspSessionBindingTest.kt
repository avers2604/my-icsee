package myicsee.core

fun main() {
    val origin = "rtsp://192.168.1.20/live"
    fun setup(): RtspSession {
        val session = RtspSession(origin, "", "")
        session.describe()
        check(session.accept(200, 1, mapOf("content-type" to "application/sdp")) == RtspOutcome.OK)
        session.setup("$origin/track1")
        check(session.accept(200, 2, mapOf("session" to "camera1;timeout=60",
            "transport" to "RTP/AVP/TCP;unicast;interleaved=0-1")) == RtspOutcome.OK)
        return session
    }
    val invalid = listOf("other", "camera1;timeout=0", "camera1;timeout=3601",
        "camera1;timeout=no", "camera1;garbage", "camera1;timeout=60;timeout=30", "")
    for (header in invalid) {
        setup().use { session ->
            session.play()
            check(session.accept(200, 3, mapOf("session" to header)) == RtspOutcome.FAILED) { "PLAY: $header" }
            check(session.phase == RtspPhase.FAILED)
        }
        setup().use { session ->
            session.play()
            check(session.accept(200, 3, emptyMap()) == RtspOutcome.OK)
            session.keepAlive()
            check(session.accept(200, 4, mapOf("session" to header)) == RtspOutcome.FAILED) { "keepalive: $header" }
        }
        setup().use { session ->
            session.teardown()
            check(session.accept(200, 3, mapOf("session" to header)) == RtspOutcome.FAILED) { "TEARDOWN: $header" }
        }
    }
    for (headers in listOf(emptyMap(), mapOf("session" to "camera1"), mapOf("session" to "camera1;timeout=60"))) {
        setup().use { session ->
            session.play()
            check(session.accept(200, 3, headers) == RtspOutcome.OK)
            session.keepAlive()
            check(session.accept(200, 4, headers) == RtspOutcome.OK)
            session.teardown()
            check(session.accept(200, 5, headers) == RtspOutcome.OK)
            check(session.phase == RtspPhase.CLOSED)
        }
    }
    println("RTSP session binding: 21 invalid and 9 compatible responses passed")
}
