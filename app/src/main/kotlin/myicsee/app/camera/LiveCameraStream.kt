package myicsee.app.camera

import android.net.Network
import android.os.Handler
import android.os.Looper
import android.util.Rational
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import myicsee.app.R
import kotlin.math.roundToInt

private const val CONNECT_MS = 15_000L
private const val REBUFFER_MS = 12_000L
private const val MAX_PIP_ASPECT = 2.39
private const val RATIO_SCALE = 1000
private const val DEFAULT_WIDTH = 16
private const val DEFAULT_HEIGHT = 9

/** One decoder and its deadlines per lens. Ignore callbacks from retired decoders. */
@OptIn(markerClass = [UnstableApi::class])
internal class LiveCameraStream(
    val index: Int,
    private val callbacks: Callbacks,
) : AutoCloseable {
    interface Callbacks {
        fun failed(
            stream: LiveCameraStream,
            @StringRes message: Int,
        )

        fun streaming(stream: LiveCameraStream)

        fun buffering(stream: LiveCameraStream)

        fun audioUnavailable(stream: LiveCameraStream)
    }

    private val main = Handler(Looper.getMainLooper())
    private val deadline = Runnable { callbacks.failed(this, R.string.camera_preview_timeout) }
    private var frame: CameraVideoFrame? = null
    private var player: ExoPlayer? = null
    private var events: Player.Listener? = null
    var rendered = false
        private set
    val playing get() = player != null
    var quality: CameraProfile? = null

    fun open(
        target: CameraVideoFrame,
        profile: CameraProfile,
        route: Network,
        dual: Boolean,
    ) {
        if (playing) return
        val error =
            when {
                CameraStreamPolicy.playbackUri(profile) == null -> R.string.camera_preview_credentials
                CameraReachability.network(target.context, profile) != route -> R.string.camera_preview_network
                else -> null
            }
        if (error != null) {
            callbacks.failed(this, error)
            return
        }
        try {
            frame = target
            val current = Media3LiveFactory.player(target.context, if (dual) 2 else 1, false)
            player = current
            current.setVideoSurfaceView(target.surface)
            current.volume = 0f
            configureTracks(current, false)
            events = Listener(current).also { current.addListener(it) }
            if (player === current) {
                current.setMediaSource(Media3LiveFactory.source(target.context, route, profile))
            }
            if (player === current) {
                waitForFrame(CONNECT_MS)
                current.prepare()
            }
            if (player === current) current.play()
        } catch (_: RuntimeException) {
            callbacks.failed(this, R.string.camera_preview_failed)
        }
    }

    private fun waitForFrame(delay: Long) {
        main.removeCallbacks(deadline)
        main.postDelayed(deadline, delay)
        callbacks.buffering(this)
    }

    private fun ready() {
        main.removeCallbacks(deadline)
        callbacks.streaming(this)
    }

    private inner class Listener(
        private val current: ExoPlayer,
    ) : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) {
            if (player === current && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO)) {
                callbacks.audioUnavailable(this@LiveCameraStream)
            }
        }

        override fun onRenderedFirstFrame() {
            if (player !== current) return
            rendered = true
            ready()
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (player === current) {
                frame?.videoSize(videoSize.width, videoSize.height, videoSize.pixelWidthHeightRatio)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (player !== current) return
            when (playbackState) {
                Player.STATE_IDLE -> Unit
                Player.STATE_ENDED -> callbacks.failed(this@LiveCameraStream, R.string.camera_preview_failed)
                Player.STATE_BUFFERING -> if (rendered) waitForFrame(if (index == 0) REBUFFER_MS else CONNECT_MS)
                Player.STATE_READY -> if (rendered) ready()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (player === current) callbacks.failed(this@LiveCameraStream, R.string.camera_preview_failed)
        }
    }

    private fun configureTracks(
        current: ExoPlayer,
        enabled: Boolean,
    ) {
        current.trackSelectionParameters =
            current.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !enabled)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
    }

    fun audio(enabled: Boolean) {
        val current = player ?: return
        current.volume = 0f
        val attributes =
            AudioAttributes
                .Builder()
                .setUsage(
                    C.USAGE_MEDIA,
                ).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                .build()
        current.setAudioAttributes(attributes, enabled)
        configureTracks(current, enabled)
        if (enabled && player === current) current.volume = 1f
    }

    fun pipRatio(): Rational {
        val size = player?.videoSize
        if (size != null && size.width > 0 && size.height > 0) {
            val aspect = size.width.toDouble() * size.pixelWidthHeightRatio / size.height
            if (aspect in 1 / MAX_PIP_ASPECT..MAX_PIP_ASPECT) {
                return Rational((aspect * RATIO_SCALE).roundToInt(), RATIO_SCALE)
            }
        }
        return Rational(DEFAULT_WIDTH, DEFAULT_HEIGHT)
    }

    override fun close() {
        main.removeCallbacks(deadline)
        val old = player
        val target = frame
        val listener = events
        player = null
        rendered = false
        events = null
        frame = null
        target?.resetAnalysisVideo()
        if (old != null) {
            if (listener != null) runCatching { old.removeListener(listener) }
            if (target != null) runCatching { old.clearVideoSurfaceView(target.surface) }
            runCatching { old.release() }
        }
    }
}
