package myicsee.app.camera

import android.content.Context
import android.net.Network
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import myicsee.core.PlaybackBufferPolicy

private const val MAX_BUFFER_MS = 5000
private const val PLAY_BUFFER_MS = 1000
private const val RTSP_TIMEOUT_MS = 8000
private const val START_BUFFER_MS = 500

/** Common construction only. Activities remain owners of Surface, listeners and lifecycle. */
@OptIn(markerClass = [UnstableApi::class])
internal object Media3LiveFactory {
    @JvmStatic fun player(
        context: Context,
        lenses: Int,
        card: Boolean,
    ): ExoPlayer =
        ExoPlayer
            .Builder(context)
            .setLoadControl(
                DefaultLoadControl
                    .Builder()
                    .setBufferDurationsMs(PLAY_BUFFER_MS, MAX_BUFFER_MS, START_BUFFER_MS, PLAY_BUFFER_MS)
                    .setTargetBufferBytes(PlaybackBufferPolicy.targetBytes(lenses, card))
                    .setPrioritizeTimeOverSizeThresholds(false)
                    .setBackBuffer(0, false)
                    .build(),
            ).build()

    @JvmStatic fun source(
        context: Context,
        network: Network,
        profile: CameraProfile,
    ): RtspMediaSource =
        RtspMediaSource
            .Factory()
            .setForceUseRtpTcp(true)
            .setTimeoutMs(RTSP_TIMEOUT_MS.toLong())
            .setDebugLoggingEnabled(false)
            .setSocketFactory(CameraSocketFactory(context, network, profile))
            .createMediaSource(MediaItem.fromUri(requireNotNull(CameraStreamPolicy.playbackUri(profile))))
}
