package myicsee.app.camera

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat

/** Capability query only; no codec allocation or software fallback. Runtime configure remains authoritative. */
internal object HevcDecoderProbe {
    fun hardwareDecoder(width:Int,height:Int,fps:Int?,profile:Int?=null):String? {
        if(width !in 8..8192 || height !in 8..8192 || (fps!=null && fps !in 1..120))return null
        val mime=MediaFormat.MIMETYPE_VIDEO_HEVC
        val format=MediaFormat.createVideoFormat(mime,width,height).apply{if(fps!=null)setInteger(MediaFormat.KEY_FRAME_RATE,fps);if(profile!=null)setInteger(MediaFormat.KEY_PROFILE,profile)}
        return runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { info ->
                !info.isEncoder && info.isHardwareAccelerated && !info.isSoftwareOnly &&
                    info.supportedTypes.any{it.equals(mime,true)} && runCatching {
                        val caps=info.getCapabilitiesForType(mime)
                        caps.colorFormats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface) &&
                            caps.isFormatSupported(format)
                    }.getOrDefault(false)
            }?.name
        }.getOrNull()
    }
}
