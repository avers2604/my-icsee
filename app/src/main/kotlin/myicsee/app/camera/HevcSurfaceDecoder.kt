package myicsee.app.camera

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Handler
import android.os.SystemClock
import android.view.Surface
import myicsee.core.HevcConfig
import myicsee.core.HevcRtpAssembler
import myicsee.core.HevcTimedFrame
import myicsee.core.LiveRenderClock
import java.io.IOException
import java.nio.ByteBuffer

private const val DRAIN_TIMEOUT_MS = 2000
private const val FEED_TIMEOUT_MS = 1500
private const val MAX_DRAIN_FRAMES = 64
private const val POLL_US = 10000L

/** Finite diagnostic sink. All codec calls belong to the same worker. Surface remains caller-owned. */
internal class HevcSurfaceDecoder(
    private val surface: Surface,
    private val active: () -> Boolean,
    private val onSize: ((Int, Int) -> Unit)? = null,
    private val renderHandler: Handler? = null,
    private val onRendered: (() -> Unit)? = null,
) : AutoCloseable {
    private var codec: MediaCodec? = null
    private var config: ByteArray? = null
    private val info = MediaCodec.BufferInfo()
    private val renderClock = LiveRenderClock()
    var droppedForTiming = 0
        private set
    private var lastPts = 0L
    var submitted = 0
        private set
    var releasedForRender = 0
        private set

    private fun checkActive() {
        if (!active() || !surface.isValid) throw IOException("HEVC decoder cancelled")
    }

    private fun configure(frame: HevcTimedFrame) {
        release()
        checkActive()
        val unit = frame.unit
        requireKey(unit.key)
        val metadata = HevcConfig.fromAnnexB(unit.configuration) ?: throw IOException("Unsupported HEVC configuration")
        val profile =
            if (metadata.profile ==
                1
            ) {
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain
            } else {
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10
            }
        val name =
            HevcDecoderProbe.hardwareDecoder(metadata.codedWidth, metadata.codedHeight, null, profile)
                ?: throw IOException("No hardware HEVC decoder")
        val format =
            MediaFormat
                .createVideoFormat(
                    MediaFormat.MIMETYPE_VIDEO_HEVC,
                    metadata.codedWidth,
                    metadata.codedHeight,
                ).apply {
                    setInteger(MediaFormat.KEY_PROFILE, profile)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, HevcRtpAssembler.LIMIT)
                    setByteBuffer("csd-0", ByteBuffer.wrap(unit.configuration.copyOf()))
                }
        val next = MediaCodec.createByCodecName(name)
        try {
            checkActive()
            next.configure(format, surface, null, 0)
            next.start()
            if (renderHandler != null && onRendered != null) {
                next.setOnFrameRenderedListener({ _, _, _ -> onRendered.invoke() }, renderHandler)
            }
            config = unit.configuration.copyOf()
            codec = next
        } finally {
            if (codec !== next) {
                runCatching { next.stop() }
                runCatching { next.release() }
            }
        }
        onSize?.invoke(metadata.width, metadata.height)
    }

    private fun requireKey(key: Boolean) {
        if (!key) throw IOException("HEVC key frame required")
    }

    fun accept(frame: HevcTimedFrame) {
        checkActive()
        val unit = frame.unit
        require(unit.bytes.size in 1..HevcRtpAssembler.LIMIT && frame.ptsUs >= 0)
        if (codec == null || unit.reconfigure || config?.contentEquals(unit.configuration) != true) configure(frame)
        val current = checkNotNull(codec)
        val deadline = SystemClock.elapsedRealtime() + FEED_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            checkActive()
            val index = current.dequeueInputBuffer(POLL_US)
            if (index >= 0) {
                current.enqueue(index, unit.bytes, frame.ptsUs)
                lastPts = maxOf(lastPts, frame.ptsUs)
                submitted++
                drain(current, 0L)
                return
            }
            drain(current, 0L)
        }
        throw IOException("HEVC input timeout")
    }

    private fun drain(
        current: MediaCodec,
        waitUs: Long,
    ): Boolean {
        var wait = waitUs
        var remaining = MAX_DRAIN_FRAMES
        while (remaining-- > 0) {
            checkActive()
            val index = current.dequeueOutputBuffer(info, wait)
            wait = 0L
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) break
            if (index >= 0 && releaseOutput(current, index)) return true
        }
        return false
    }

    private fun releaseOutput(
        current: MediaCodec,
        index: Int,
    ): Boolean {
        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
        val render = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && (!eos || info.size > 0)
        val target = if (render) renderClock.targetNs(info.presentationTimeUs, System.nanoTime()) else null
        if (target != null) {
            current.releaseOutputBuffer(index, target)
            releasedForRender++
        } else {
            current.releaseOutputBuffer(index, false)
            if (render) droppedForTiming++
        }
        return eos
    }

    fun finish() {
        val current = codec ?: return
        val deadline = SystemClock.elapsedRealtime() + DRAIN_TIMEOUT_MS
        var sent = false
        while (SystemClock.elapsedRealtime() < deadline) {
            checkActive()
            if (!sent) {
                val index = current.dequeueInputBuffer(POLL_US)
                if (index >=
                    0
                ) {
                    current.queueInputBuffer(index, 0, 0, lastPts + 1, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    sent = true
                }
            }
            if (drain(current, POLL_US)) return
        }
        throw IOException("HEVC output timeout")
    }

    private fun release() {
        val old = codec
        codec = null
        config = null
        renderClock.reset()
        if (old != null) {
            runCatching { old.stop() }
            runCatching { old.release() }
        }
    }

    override fun close() {
        release()
    }
}
