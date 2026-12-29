package myicsee.app.camera

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.rtsp.RtspMediaSource.RtspPlaybackException
import myicsee.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.IOException
import java.net.SocketTimeoutException

@OptIn(markerClass = [UnstableApi::class])
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class LiveFailureAndroidTest {
    @Test
    fun wrappedStatusAndTransportTakePriorityOverGenericSourceError() {
        fun classify(
            code: Int,
            cause: Throwable? = null,
        ) = LiveFailure.exception(PlaybackException("Source error", cause, code))
        val setup = IOException("failed", RtspPlaybackException("SETUP 461"))
        assertEquals(R.string.live_rtsp_461, classify(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, setup))
        val timeout = IOException("failed", SocketTimeoutException())
        assertEquals(R.string.live_rtsp_timeout, classify(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, timeout))
        assertEquals(R.string.live_rtsp_io, classify(PlaybackException.ERROR_CODE_IO_UNSPECIFIED))
        assertEquals(R.string.live_decode_failed, classify(PlaybackException.ERROR_CODE_DECODING_FAILED))
        assertEquals(R.string.live_decoder_busy, classify(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED))
    }

    @Test
    fun trackChangesDuringPreparationDoNotRejectSelectedVideo() {
        fun tracks(
            mime: String,
            support: Int,
            selected: Boolean = false,
        ): Tracks {
            val group = TrackGroup("test", Format.Builder().setSampleMimeType(mime).build())
            return Tracks(listOf(Tracks.Group(group, false, intArrayOf(support), booleanArrayOf(selected))))
        }
        assertNull(LiveFailure.videoIssue(Tracks.EMPTY))
        val audio = tracks(MimeTypes.AUDIO_AAC, C.FORMAT_HANDLED)
        assertEquals(R.string.live_rtsp_no_video, LiveFailure.videoIssue(audio) ?: 0)
        val unsupported = tracks(MimeTypes.VIDEO_H265, C.FORMAT_UNSUPPORTED_SUBTYPE)
        assertEquals(R.string.live_stream_unsupported, LiveFailure.videoIssue(unsupported) ?: 0)
        assertNull(LiveFailure.videoIssue(tracks(MimeTypes.VIDEO_H265, C.FORMAT_EXCEEDS_CAPABILITIES, true)))
        assertNull(LiveFailure.videoIssue(tracks(MimeTypes.VIDEO_H264, C.FORMAT_HANDLED)))
    }

    @Test
    fun synchronousReleaseKeepsOneSanitizedSnapshotUntilCameraChange() {
        val failures = mutableListOf<Int>()
        val callbacks =
            object : LiveCameraStream.Callbacks {
                override fun failed(
                    stream: LiveCameraStream,
                    message: Int,
                ) {
                    failures.add(message)
                    stream.close()
                }

                override fun streaming(stream: LiveCameraStream) = Unit

                override fun buffering(stream: LiveCameraStream) = Unit

                override fun audioUnavailable(stream: LiveCameraStream) = Unit
            }
        val stream = LiveCameraStream(0, callbacks)
        ReflectionHelpers.setField(stream, "stats", LivePlaybackStats(SystemClock.elapsedRealtime(), 50))
        val fail = LiveCameraStream::class.java.getDeclaredMethod("fail", Integer.TYPE).apply { isAccessible = true }
        fail.invoke(stream, R.string.live_rtsp_401)
        fail.invoke(stream, R.string.live_rtsp_no_frame)
        assertEquals(listOf(R.string.live_rtsp_401), failures)
        assertEquals(R.string.live_rtsp_401, stream.lastFailure ?: 0)
        val report = checkNotNull(stream.diagnostics())
        val context = RuntimeEnvironment.getApplication()
        assertTrue(report.finished)
        assertTrue(report.describe(context).contains(context.getString(R.string.live_no_frame)))
        stream.clearFailure()
        assertNull(stream.lastFailure)
        assertNull(stream.diagnostics())
    }
}
