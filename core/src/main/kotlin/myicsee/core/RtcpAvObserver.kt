package myicsee.core

private const val AUDIO_RTCP = 3
private const val STALE_MS = 5000L
private const val UINT32_MASK = 0xffffffffL

/** Per-session capture-time diagnostic. Never changes the playout clock. */
class RtcpAvObserver {
    private class Track {
        var source: Long? = null
        var rtp = 0L
        var sampledAt = -1L
        var sr: RtcpSenderReport? = null
        var reportedAt = -1L
    }

    private var video = Track()
    private var audio = Track()

    fun reset() {
        video = Track()
        audio = Track()
    }

    private fun track(channel: Int) =
        when (channel) {
            0, 1 -> video
            2, AUDIO_RTCP -> audio
            else -> null
        }

    fun sample(
        channel: Int,
        ssrc: Long,
        rtp: Long,
        nowMs: Long,
    ): Boolean {
        if (channel != 0 && channel != 2) return false
        if (ssrc !in 0..UINT32_MASK || rtp !in 0..UINT32_MASK || nowMs < 0) return false
        val t = track(channel) ?: return false
        if (t.source?.let { it != ssrc } == true || nowMs < t.sampledAt || nowMs < t.reportedAt) return false
        t.source = ssrc
        t.rtp = rtp
        t.sampledAt = nowMs
        return true
    }

    fun report(
        channel: Int,
        bytes: ByteArray,
        nowMs: Long,
    ): Boolean {
        if (channel != 1 && channel != AUDIO_RTCP || nowMs < 0) return false
        val t = track(channel) ?: return false
        if (nowMs < t.reportedAt || nowMs < t.sampledAt) return false
        val sr = RtcpSenderReport.parse(bytes, t.source ?: return false) ?: return false
        t.sr = sr
        t.reportedAt = nowMs
        return true
    }

    fun offsetUs(nowMs: Long): Long? {
        if (nowMs < 0) return null
        val vsr = video.sr ?: return null
        val asr = audio.sr ?: return null
        if (listOf(video.sampledAt, audio.sampledAt, video.reportedAt, audio.reportedAt).any {
                it < 0 ||
                    nowMs < it ||
                    nowMs - it > STALE_MS
            }
        ) {
            return null
        }
        return RtcpAvClock.audioMinusVideoUs(vsr, asr, video.rtp, audio.rtp)
    }
}
