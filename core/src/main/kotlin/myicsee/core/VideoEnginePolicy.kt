package myicsee.core

import java.util.Locale

enum class LiveCodec { AVC, HEVC, UNKNOWN }

enum class LiveEngine { MEDIA3, HEVC_RTSP, UNAVAILABLE }

object VideoEnginePolicy {
    fun codec(value: String?): LiveCodec =
        when (value?.trim()?.uppercase(Locale.ROOT)) {
            "H264", "H.264", "AVC" -> LiveCodec.AVC
            "H265", "H.265", "HEVC" -> LiveCodec.HEVC
            else -> LiveCodec.UNKNOWN
        }

    fun select(
        codec: LiveCodec,
        hevcTransportVerified: Boolean,
        hevcDecoderAvailable: Boolean,
    ): LiveEngine =
        when (codec) {
            LiveCodec.AVC, LiveCodec.UNKNOWN -> LiveEngine.MEDIA3
            LiveCodec.HEVC ->
                if (hevcTransportVerified &&
                    hevcDecoderAvailable
                ) {
                    LiveEngine.HEVC_RTSP
                } else {
                    LiveEngine.UNAVAILABLE
                }
        }
}

enum class LivePhase { CONNECTING, BUFFERING, READY, FAILED, ENDED, CLOSED }

data class VideoMetrics(
    val phase: LivePhase,
    val firstFrameMs: Long?,
)

/** Main-thread session state; timestamps supplied by a monotonic clock. No endpoint or credentials. */
class VideoSessionMetrics(
    private val startedMs: Long,
) {
    private var phase = LivePhase.CONNECTING
    private var firstFrameMs: Long? = null

    private fun active() = phase !in setOf(LivePhase.FAILED, LivePhase.ENDED, LivePhase.CLOSED)

    fun ready() {
        if (active()) phase = LivePhase.READY
    }

    fun buffering() {
        if (active()) phase = LivePhase.BUFFERING
    }

    fun firstFrame(nowMs: Long) {
        if (active() &&
            firstFrameMs == null &&
            nowMs >= startedMs
        ) {
            firstFrameMs = nowMs - startedMs
        }
    }

    fun fail() {
        if (active()) phase = LivePhase.FAILED
    }

    fun end() {
        if (active()) phase = LivePhase.ENDED
    }

    fun close() {
        phase = LivePhase.CLOSED
    }

    fun snapshot() = VideoMetrics(phase, firstFrameMs)
}
