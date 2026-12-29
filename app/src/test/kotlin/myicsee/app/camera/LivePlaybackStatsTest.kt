package myicsee.app.camera

import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import myicsee.app.R
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(markerClass = [UnstableApi::class])
class LivePlaybackStatsTest {
    @Test
    fun hevcPreferenceRetainsSoftwareFallbackAndExistingOrderWithinGroups() {
        fun decoder(
            name: String,
            hardware: Boolean,
        ) = MediaCodecInfo.newInstance(
            name,
            MimeTypes.VIDEO_H265,
            MimeTypes.VIDEO_H265,
            null,
            hardware,
            !hardware,
            hardware,
            false,
            false,
        )
        val software = decoder("soft", false)
        val first = decoder("hw-1", true)
        val second = decoder("hw-2", true)
        val original = listOf(software, first, second)
        assertEquals(listOf(first, second, software), orderLiveDecoders(MimeTypes.VIDEO_H265, original))
        assertEquals(original, orderLiveDecoders(MimeTypes.VIDEO_H264, original))
        assertEquals(listOf(software), orderLiveDecoders(MimeTypes.VIDEO_H265, listOf(software)))
        assertTrue(orderLiveDecoders(MimeTypes.VIDEO_H265, emptyList()).isEmpty())
    }

    @Test
    fun decoderErrorsAreDistinctFromNetworkFailures() {
        assertEquals(
            R.string.live_stream_unsupported,
            livePlaybackFailure(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED),
        )
        assertEquals(
            R.string.live_decoder_busy,
            livePlaybackFailure(PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED),
        )
        assertEquals(
            R.string.camera_preview_failed,
            livePlaybackFailure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT),
        )
    }

    @Test
    fun startupAndSurfaceChangesDoNotCountAsStalls() {
        val session = LivePlaybackStats(1_000L, 76)
        session.buffering()
        session.ready()
        session.firstFrame(1_210L)
        session.firstFrame(1_710L)
        val initial = session.snapshot(2_000L, 90, 76)
        assertEquals(210L, initial.firstFrameMs)
        assertEquals(0, initial.stalls)
        session.buffering()
        session.buffering()
        session.ready()
        session.buffering()
        val later = session.snapshot(11_500L, 220, 75)
        assertEquals(210L, later.firstFrameMs)
        assertEquals(2, later.stalls)
        assertEquals(220L, later.bufferedMs)
        assertEquals(10L, later.durationSeconds)
        assertEquals(76, later.startCharge)
        assertEquals(75, later.currentCharge)
    }

    @Test
    fun replacementDecoderAndFreshSessionAreIndependent() {
        val first = LivePlaybackStats(10L, null)
        first.decoder = LiveDecoder("video/hevc", hardware = true, software = false, lowLatencyRequested = true)
        val report = first.snapshot(100L, 10, null)
        assertTrue(checkNotNull(report.decoder).lowLatencyRequested)
        first.decoder = LiveDecoder("video/hevc", hardware = false, software = true, lowLatencyRequested = false)
        val fallback = checkNotNull(first.snapshot(500L, 300, null).decoder)
        assertTrue(fallback.software)
        assertFalse(fallback.lowLatencyRequested)
        assertTrue(checkNotNull(report.decoder).hardware)
        val second = LivePlaybackStats(600L, null)
        second.firstFrame(570L)
        val initial = second.snapshot(610L, -1, null)
        assertNull(initial.decoder)
        assertNull(initial.firstFrameMs)
        assertEquals(0L, initial.bufferedMs)
        assertNull(initial.currentCharge)
    }
}
