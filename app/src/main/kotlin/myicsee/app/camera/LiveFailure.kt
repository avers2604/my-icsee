package myicsee.app.camera

import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.media3.common.C
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import myicsee.app.R
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeoutException

/**
 * Media3 1.4.1 and 1.8 wrap RTSP status lines in IOExceptions. The other messages can include a
 * complete URI, header or SDP line. Retain only an allowlisted resource ID, never raw throwables.
 */
@OptIn(markerClass = [UnstableApi::class])
internal object LiveFailure {
    private const val MAX_CAUSES = 12
    private val status =
        Regex("(?:OPTIONS|DESCRIBE|SETUP|PLAY|PAUSE|TEARDOWN|GET_PARAMETER|SET_PARAMETER) ([45][0-9]{2})")

    fun accessIssue(
        @StringRes message: Int?,
    ): Boolean =
        message == R.string.live_rtsp_401 ||
            message == R.string.live_rtsp_403 ||
            message == R.string.live_rtsp_auth_format

    @StringRes
    fun exception(error: Throwable): Int {
        val chain = generateSequence(error) { it.cause }.take(MAX_CAUSES).toList()
        return chain.firstNotNullOfOrNull(::protocol)
            ?: chain.firstNotNullOfOrNull(::transport)
            ?: chain.filterIsInstance<PlaybackException>().firstNotNullOfOrNull { playerFailureCode(it.errorCode) }
            ?: R.string.live_rtsp_error
    }

    @StringRes
    private fun protocol(error: Throwable): Int? =
        when (error) {
            is ParserException -> parser(error)
            is IOException -> error.message?.let(::response)
            is IllegalArgumentException -> mediaParameters(error.message)
            else -> null
        }

    @StringRes
    private fun response(message: String): Int? =
        when (message) {
            "No playable track." -> R.string.live_rtsp_no_video
            "SDP format error." -> R.string.live_rtsp_sdp
            "DESCRIBE not supported." -> R.string.live_rtsp_describe
            "RTSP destination unavailable", "Network changed", "LAN changed" -> R.string.camera_preview_network
            else ->
                status
                    .matchEntire(message)
                    ?.groupValues
                    ?.get(1)
                    ?.let(::reply)
        }

    @StringRes
    private fun reply(code: String): Int =
        when (code) {
            "401" -> R.string.live_rtsp_401
            "403" -> R.string.live_rtsp_403
            "404" -> R.string.live_rtsp_404
            "461" -> R.string.live_rtsp_461
            "408", "504" -> R.string.live_rtsp_timeout
            "453", "503" -> R.string.live_rtsp_busy
            else -> R.string.live_rtsp_rejected
        }

    @StringRes
    private fun mediaParameters(message: String?): Int? =
        when (message) {
            "missing sprop-vps parameter", "missing sprop-sps parameter", "missing sprop-pps parameter" ->
                R.string.live_rtsp_hevc
            "missing attribute fmtp", "missing sprop parameter", "empty sprop value" -> R.string.live_rtsp_sdp
            else -> null
        }

    @StringRes
    private fun parser(error: ParserException): Int? {
        val text = error.message.orEmpty()
        return when {
            text.startsWith("Missing WWW-Authenticate header in a 401 response.") ||
                text.startsWith("Invalid WWW-Authenticate header ") -> R.string.live_rtsp_auth_format
            text.startsWith("Missing mandatory session or transport header") -> R.string.live_rtsp_setup
            error.dataType == C.DATA_TYPE_MANIFEST -> R.string.live_rtsp_sdp
            error.dataType == C.DATA_TYPE_MEDIA -> R.string.live_decode_failed
            else -> null
        }
    }

    @StringRes
    private fun transport(error: Throwable): Int? =
        when (error) {
            is SocketTimeoutException, is TimeoutException -> R.string.live_rtsp_timeout
            is NoRouteToHostException, is UnknownHostException -> R.string.camera_preview_network
            is ConnectException -> R.string.live_rtsp_connect
            is SocketException, is EOFException -> R.string.live_rtsp_socket
            else -> null
        }

    // Empty tracks during initial preparation or selected tracks above advertised limits are not failures.
    @StringRes
    fun videoIssue(tracks: Tracks): Int? =
        when {
            tracks.isEmpty || tracks.isTypeSelected(C.TRACK_TYPE_VIDEO) -> null
            !tracks.containsType(C.TRACK_TYPE_VIDEO) -> R.string.live_rtsp_no_video
            !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO, true) -> R.string.live_stream_unsupported
            else -> null
        }

    @StringRes
    fun stopped(
        ended: Boolean,
        rendered: Boolean,
        @StringRes issue: Int?,
        compatible: Boolean = false,
    ): Int =
        when {
            !rendered && issue != null -> issue
            ended && rendered -> R.string.live_rtsp_ended
            ended -> R.string.live_rtsp_no_frame
            rendered -> R.string.live_rtsp_stalled
            compatible -> R.string.live_rtsp_long_timeout
            else -> R.string.live_rtsp_first_timeout
        }
}

@OptIn(markerClass = [UnstableApi::class])
@StringRes
private fun playerFailureCode(code: Int): Int? =
    when (code) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_TIMEOUT,
        -> R.string.live_rtsp_timeout
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> R.string.live_rtsp_connect
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        -> R.string.live_decode_failed
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> R.string.live_rtsp_sdp
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED -> R.string.live_rtsp_io
        else -> livePlaybackFailure(code).takeUnless { it == R.string.camera_preview_failed }
    }
