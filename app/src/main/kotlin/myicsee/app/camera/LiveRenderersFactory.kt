package myicsee.app.camera

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaFormat
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector

/** Keep Media3's device exclusions and format support checks. Only change the HEVC tie-break. */
@OptIn(markerClass = [UnstableApi::class])
internal class LiveRenderersFactory(
    context: Context,
    private val lowLatency: Boolean,
    private val stats: LivePlaybackStats?,
) : DefaultRenderersFactory(context) {
    init {
        setEnableDecoderFallback(true)
        setMediaCodecSelector { mime, secure, tunnel ->
            val decoders = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunnel)
            orderLiveDecoders(mime, decoders)
        }
    }

    override fun getCodecAdapterFactory(): MediaCodecAdapter.Factory {
        val platform = super.getCodecAdapterFactory()
        return MediaCodecAdapter.Factory { config ->
            val info = config.codecInfo
            val video = info.mimeType == MimeTypes.VIDEO_H265 || info.mimeType == MimeTypes.VIDEO_H264
            val codec = if (video) {
                createVideo(platform, config)
            } else {
                platform.createAdapter(config)
            }
            if (stats != null && (video || config.format.sampleMimeType == MimeTypes.AUDIO_AAC) &&
                config.format.drmInitData == null) ReplayAdapter(codec, config.format, stats.replay) else codec
        }
    }

    private fun createVideo(
        platform: MediaCodecAdapter.Factory,
        config: MediaCodecAdapter.Configuration,
    ): MediaCodecAdapter {
        val info = config.codecInfo
        val fastCodec = if (lowLatency && supportsLowLatency(info)) tryLowLatency(platform, config) else null
        val codec = fastCodec ?: platform.createAdapter(config)
        stats?.decoder = LiveDecoder(info.mimeType, info.hardwareAccelerated, info.softwareOnly, fastCodec != null)
        return codec
    }

    private fun tryLowLatency(
        platform: MediaCodecAdapter.Factory,
        config: MediaCodecAdapter.Configuration,
    ): MediaCodecAdapter? {
        // Some vendors advertise the option and reject it for a particular profile. Retry once
        // without the key, then let Media3 handle all further decoder initialization failures.
        config.mediaFormat.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        val codec =
            try {
                platform.createAdapter(config)
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: MediaCodec.CodecException) {
                null
            }
        if (codec == null) config.mediaFormat.removeKey(MediaFormat.KEY_LOW_LATENCY)
        return codec
    }

    private fun supportsLowLatency(info: MediaCodecInfo) =
        info.hardwareAccelerated &&
            !info.softwareOnly &&
            info.capabilities?.isFeatureSupported(CodecCapabilities.FEATURE_LowLatency) == true
}

@OptIn(markerClass = [UnstableApi::class])
internal fun orderLiveDecoders(
    mime: String,
    decoders: List<MediaCodecInfo>,
) = if (mime == MimeTypes.VIDEO_H265) {
    decoders.sortedByDescending { it.hardwareAccelerated && !it.softwareOnly }
} else {
    decoders
}
