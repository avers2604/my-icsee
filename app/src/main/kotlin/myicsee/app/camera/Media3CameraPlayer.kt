package myicsee.app.camera

import android.content.Context
import android.net.Network
import android.os.SystemClock
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import myicsee.core.VideoSessionMetrics

/** Existing silent Media3 card preview; no new sockets, retries, or codec assumptions. */
@OptIn(markerClass = [UnstableApi::class])
internal class Media3CameraPlayer(
    private val context: Context,
    private val network: Network,
    private val profile: CameraProfile,
    private val texture: TextureView,
) : CameraPlayer {
    private var player: ExoPlayer? = null
    private var playerListener: Player.Listener? = null
    private var used = false
    private var closed = false
    private var session = VideoSessionMetrics(SystemClock.elapsedRealtime())

    override fun metrics() = session.snapshot()

    override fun start(listener: CameraPlayer.Listener) {
        check(!used && !closed)
        used = true
        session = VideoSessionMetrics(SystemClock.elapsedRealtime())
        var configured = false
        try {
            requireNotNull(CameraStreamPolicy.playbackUri(profile))
            val current = Media3LiveFactory.player(context, 1, true, HomeVpn.selected(context, profile.id))
            player = current
            current.setVideoTextureView(texture)
            current.volume = 0f
            current.trackSelectionParameters =
                current.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
            val events =
                object : Player.Listener {
                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        if (player === current) listener.onSize(videoSize.width, videoSize.height)
                    }

                    override fun onRenderedFirstFrame() {
                        if (player !== current) return
                        session.firstFrame(SystemClock.elapsedRealtime())
                        listener.onFirstFrame()
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        if (player !== current) return
                        session.fail()
                        listener.onFailure()
                    }

                    override fun onPlaybackStateChanged(state: Int) {
                        if (player !== current) return
                        when (state) {
                            Player.STATE_IDLE -> Unit // Startup, stop and errors are reported by their own callbacks.
                            Player.STATE_BUFFERING -> session.buffering()
                            Player.STATE_READY -> session.ready()
                            Player.STATE_ENDED -> {
                                session.end()
                                listener.onEnded()
                            }
                        }
                    }
                }
            playerListener = events
            current.addListener(events)
            current.setMediaSource(Media3LiveFactory.source(context, network, profile))
            if (player === current) current.prepare()
            if (player === current) current.play()
            configured = true
        } finally {
            if (!configured) close()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        val old = player
        val events = playerListener
        player = null
        playerListener = null
        session.close()
        if (old != null) {
            if (events != null) runCatching { old.removeListener(events) }
            runCatching { old.clearVideoTextureView(texture) }
            runCatching { old.release() }
        }
    }
}
