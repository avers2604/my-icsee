package myicsee.app.camera

import android.content.Context
import android.net.Network
import android.os.SystemClock
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import myicsee.core.PlaybackBufferPolicy
import myicsee.core.VideoSessionMetrics

/** Existing silent Media3 card preview; no new sockets, retries, or codec assumptions. */
@OptIn(markerClass = [UnstableApi::class])
internal class Media3CameraPlayer(
    private val context: Context,
    private val network: Network,
    private val profile: CameraProfile,
    private val texture: TextureView
) : CameraPlayer {
    private var player: ExoPlayer? = null
    private var used = false
    private var closed = false
    private val session = VideoSessionMetrics(SystemClock.elapsedRealtime())
    override fun metrics() = session.snapshot()
    override fun start(listener: CameraPlayer.Listener) {
        check(!used && !closed)
        used = true
        val uri = requireNotNull(CameraStreamPolicy.playbackUri(profile))
        val current = ExoPlayer.Builder(context)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(1000,5000,500,1000)
                .setTargetBufferBytes(PlaybackBufferPolicy.targetBytes(1,true))
                .setPrioritizeTimeOverSizeThresholds(false).setBackBuffer(0,false).build())
            .build()
        player = current
        current.setVideoTextureView(texture)
        current.volume = 0f
        current.trackSelectionParameters = current.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,true).setTrackTypeDisabled(C.TRACK_TYPE_TEXT,true).build()
        current.addListener(object : Player.Listener {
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
                    Player.STATE_BUFFERING -> session.buffering()
                    Player.STATE_READY -> session.ready()
                    Player.STATE_ENDED -> { session.end(); listener.onEnded() }
                }
            }
        })
        current.setMediaSource(RtspMediaSource.Factory().setForceUseRtpTcp(true)
            .setTimeoutMs(8000).setDebugLoggingEnabled(false)
            .setSocketFactory(CameraSocketFactory(context,network,profile))
            .createMediaSource(MediaItem.fromUri(uri)))
        current.prepare()
        current.play()
    }
    override fun close() {
        if (closed) return
        closed = true
        val old = player
        player = null
        session.close()
        if (old != null) {
            runCatching { old.clearVideoTextureView(texture) }
            runCatching { old.release() }
        }
    }
}
