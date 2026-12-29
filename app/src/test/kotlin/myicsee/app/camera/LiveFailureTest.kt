package myicsee.app.camera

import androidx.annotation.OptIn
import androidx.media3.common.ParserException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.rtsp.RtspMediaSource.RtspPlaybackException
import myicsee.app.R
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(markerClass = [UnstableApi::class])
class LiveFailureTest {
    private fun failure(cause: Throwable) =
        LiveFailure.exception(IOException("rtsp://user:secret@example.invalid", cause))

    @Test
    fun exactMedia3StatusesSurviveTimelineAndPlaybackWrappers() {
        val statuses =
            mapOf(
                "DESCRIBE 401" to R.string.live_rtsp_401,
                "OPTIONS 403" to R.string.live_rtsp_403,
                "DESCRIBE 404" to R.string.live_rtsp_404,
                "SETUP 461" to R.string.live_rtsp_461,
                "PLAY 453" to R.string.live_rtsp_busy,
                "PLAY 503" to R.string.live_rtsp_busy,
                "OPTIONS 408" to R.string.live_rtsp_timeout,
                "PLAY 500" to R.string.live_rtsp_rejected,
            )
        statuses.forEach { (text, expected) ->
            assertEquals(expected, failure(RtspPlaybackException(text)))
            assertEquals(expected, failure(IOException(text)))
        }
    }

    @Test
    fun foreignNumbersAndLogFragmentsAreNeverTakenForLoginFailures() {
        listOf("401", "DESCRIBE 401\nignored", "rtsp://host/401", "OPTIONS 401 missing field", "player 403").forEach {
            assertEquals(R.string.live_rtsp_error, failure(IOException(it)))
        }
        assertFalse(LiveFailure.accessIssue(R.string.live_rtsp_404))
        assertFalse(LiveFailure.accessIssue(null))
        assertTrue(LiveFailure.accessIssue(R.string.live_rtsp_401))
        assertTrue(LiveFailure.accessIssue(R.string.live_rtsp_403))
        assertTrue(LiveFailure.accessIssue(R.string.live_rtsp_auth_format))
    }

    @Test
    fun typedNetworkErrorsIgnoreGenericWrapping() {
        assertEquals(R.string.live_rtsp_timeout, failure(RtspPlaybackException(SocketTimeoutException())))
        assertEquals(R.string.live_rtsp_connect, failure(ConnectException()))
        assertEquals(R.string.camera_preview_network, failure(NoRouteToHostException()))
        assertEquals(R.string.live_rtsp_socket, failure(EOFException()))
        assertEquals(R.string.live_rtsp_socket, failure(RtspPlaybackException("rtsp://host/403", EOFException())))
    }

    @Test
    fun unsupportedChallengesAreDistinctFromAuthorizationAndSdpErrors() {
        fun manifest(message: String) =
            failure(RtspPlaybackException(ParserException.createForMalformedManifest(message, null)))
        assertEquals(R.string.live_rtsp_auth_format, manifest("Invalid WWW-Authenticate header unknown"))
        assertEquals(R.string.live_rtsp_auth_format, manifest("Missing WWW-Authenticate header in a 401 response."))
        assertEquals(R.string.live_rtsp_setup, manifest("Missing mandatory session or transport header"))
        assertEquals(R.string.live_rtsp_sdp, manifest("Malformed SDP line: media"))
        assertEquals(R.string.live_rtsp_no_video, failure(IOException("No playable track.")))
        assertEquals(R.string.live_rtsp_sdp, failure(IOException("SDP format error.")))
        assertEquals(R.string.live_rtsp_describe, failure(IOException("DESCRIBE not supported.")))
        assertEquals(
            R.string.live_rtsp_hevc,
            failure(RtspPlaybackException(IllegalArgumentException("missing sprop-sps parameter"))),
        )
    }

    @Test
    fun noAuthenticationGuessFromEndedOrTimeoutBeforeOrAfterFirstImage() {
        assertEquals(R.string.live_rtsp_no_frame, LiveFailure.stopped(true, false, null))
        assertEquals(R.string.live_rtsp_first_timeout, LiveFailure.stopped(false, false, null))
        assertEquals(R.string.live_rtsp_long_timeout, LiveFailure.stopped(false, false, null, compatible = true))
        assertEquals(R.string.live_rtsp_ended, LiveFailure.stopped(true, true, R.string.live_rtsp_no_video))
        assertEquals(R.string.live_rtsp_stalled, LiveFailure.stopped(false, true, null))
        assertEquals(R.string.live_rtsp_no_video, LiveFailure.stopped(true, false, R.string.live_rtsp_no_video))
    }

    @Test
    fun brokenWrapperCycleCannotHangTheUi() {
        val first = IOException("A")
        val second = IOException("B", first)
        first.initCause(second)
        assertEquals(R.string.live_rtsp_error, LiveFailure.exception(first))
    }
}
