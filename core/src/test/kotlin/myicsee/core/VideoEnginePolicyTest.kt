package myicsee.core

fun main() {
    check(VideoEnginePolicy.codec("H.264") == LiveCodec.AVC)
    check(VideoEnginePolicy.codec("HEVC") == LiveCodec.HEVC)
    check(VideoEnginePolicy.codec("H265") == LiveCodec.HEVC)
    check(VideoEnginePolicy.codec("H265+unknown") == LiveCodec.UNKNOWN)
    check(VideoEnginePolicy.select(LiveCodec.AVC, false, false) == LiveEngine.MEDIA3)
    check(VideoEnginePolicy.select(LiveCodec.UNKNOWN, true, true) == LiveEngine.MEDIA3)
    check(VideoEnginePolicy.select(LiveCodec.HEVC, false, true) == LiveEngine.UNAVAILABLE)
    check(VideoEnginePolicy.select(LiveCodec.HEVC, true, false) == LiveEngine.UNAVAILABLE)
    check(VideoEnginePolicy.select(LiveCodec.HEVC, true, true) == LiveEngine.HEVC_RTSP)
    val state = VideoSessionMetrics(100)
    check(state.snapshot().phase == LivePhase.CONNECTING)
    state.ready(); check(state.snapshot().phase == LivePhase.READY)
    state.firstFrame(140); state.firstFrame(180)
    check(state.snapshot().firstFrameMs == 40L)
    state.buffering(); check(state.snapshot().phase == LivePhase.BUFFERING)
    state.ready(); state.fail(); state.ready(); state.firstFrame(190)
    check(state.snapshot().phase == LivePhase.FAILED)
    state.close(); state.fail(); check(state.snapshot().phase == LivePhase.CLOSED)
    println("K07 video policy checks passed")
}
