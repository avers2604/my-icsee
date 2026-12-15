package myicsee.core

fun main() {
    val host = "rtsp://192.168.1.20"
    val invalid = listOf("/../live", "/..", "/a/../live", "/a/./live", "//live",
        "/a//live", "/%2e%2e/live", "/live?token=x", "/live#fragment", "")
    for (path in invalid) check(RtspEndpoint.parse(host + path) == null) { path }
    for (url in listOf("rtsp://192.168.001.20/live", "rtsp://192.168.1.20:0554/live",
        "rtsp://192.168.1.20:0/live", "rtsp://192.168.1.20:65536/live", "rtsp://camera.local/live",
        "rtsp://8.8.8.8/live", "rtsp://user@192.168.1.20/live", "RTSP://192.168.1.20/live")) {
        check(RtspEndpoint.parse(url) == null) { url }
    }
    val implicit = checkNotNull(RtspEndpoint.parse(host + "/live"))
    val explicit = checkNotNull(RtspEndpoint.parse(host + ":554/live"))
    val otherPort = checkNotNull(RtspEndpoint.parse(host + ":8554/live"))
    val otherPath = checkNotNull(RtspEndpoint.parse(host + "/track"))
    check(RtspEndpoint.samePeer(implicit, explicit))
    check(RtspEndpoint.sameResource(implicit, explicit))
    check(!RtspEndpoint.samePeer(implicit, otherPort))
    check(!RtspEndpoint.sameResource(implicit, otherPath))
    check(RtspEndpoint.parse(host + "/") != null)
    check(RtspEndpoint.parse("rtsp://10.0.0.1:8554/a;b=1") != null)
    println("RTSP endpoint fixtures passed")
}
