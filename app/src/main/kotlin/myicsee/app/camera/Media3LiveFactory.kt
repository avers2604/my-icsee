package myicsee.app.camera

import android.content.Context
import android.net.Network
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import myicsee.core.PlaybackBufferPolicy

private const val RTSP_TIMEOUT_MS = 8000L
internal const val COMPATIBLE_CONNECT_MS = 25_000L

/** Common construction only. Activities remain owners of Surface, listeners and lifecycle. */
@OptIn(markerClass = [UnstableApi::class])
internal object Media3LiveFactory {
    init {
        // Media3 logs nested source exceptions before listeners run. They may include a track URI.
        Log.setLogLevel(Log.LOG_LEVEL_OFF)
    }

    @JvmStatic
    @JvmOverloads
    fun player(
        context: Context,
        lenses: Int,
        card: Boolean,
        remote: Boolean = false,
        stats: LivePlaybackStats? = null,
    ): ExoPlayer {
        val compatible = stats?.compatible == true
        val buffer = PlaybackBufferPolicy.thresholds(remote || compatible)
        // Cards, dual lenses and remote sessions never request the low-latency decoder.
        val lowLatency =
            !compatible && PlaybackBufferPolicy.lowLatency(lenses, card, remote, powerSave = false) &&
                context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == false &&
                !streamHot(context)
        return ExoPlayer
            .Builder(context, LiveRenderersFactory(context, lowLatency, stats))
            .setLoadControl(
                DefaultLoadControl
                    .Builder()
                    .setBufferDurationsMs(buffer.minMs, buffer.maxMs, buffer.startMs, buffer.resumeMs)
                    .setTargetBufferBytes(PlaybackBufferPolicy.targetBytes(lenses, card))
                    .setPrioritizeTimeOverSizeThresholds(false)
                    .setBackBuffer(0, false)
                    .build(),
            ).build()
    }

    @JvmStatic
    @JvmOverloads
    fun source(
        context: Context,
        network: Network,
        profile: CameraProfile,
        stats: LivePlaybackStats? = null,
    ): RtspMediaSource =
        RtspMediaSource
            .Factory()
            .setForceUseRtpTcp(true)
            // Media3 reports end of input when no RTP arrived before this deadline.
            .setTimeoutMs(if (stats?.compatible == true) COMPATIBLE_CONNECT_MS else RTSP_TIMEOUT_MS)
            .setDebugLoggingEnabled(false)
            .setSocketFactory(CameraSocketFactory(context, network, profile))
            .createMediaSource(MediaItem.fromUri(requireNotNull(CameraStreamPolicy.playbackUri(profile))))
}
