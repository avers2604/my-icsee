package myicsee.app.camera

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.SystemClock
import android.view.Surface
import myicsee.core.ArchiveClock
import myicsee.core.ArchiveNavigation
import myicsee.core.ArchiveVideoSample
import java.io.IOException
import java.nio.ByteBuffer

private const val CLIP_LIMIT_US = 60_000_000L
private const val EOS_TIMEOUT_MS = 3000L
private const val FEED_TIMEOUT_MS = 2000L
private const val HEVC_SET_COUNT = 3
private const val KIBIBYTE = 1024
private const val MAX_DRAIN_FRAMES = 128
private const val MAX_SLEEP_MS = 20L
private const val NS_PER_MS = 1_000_000L
private const val POLL_US = 10000L

/** Single worker owns the decoder. Surface playback only, no software fallback or saved file. */
internal class ArchiveSurfaceDecoder(
    private val surface: Surface,
    private val cancelled: () -> Boolean,
    private val speed: Int,
    private val onFrame: () -> Unit,
) : AutoCloseable {
    private var codec: MediaCodec? = null
    private val clock = ArchiveClock()
    private var baseNs: Long? = null
    private var frames = 0
    private var lastPts = 0L
    private val info = MediaCodec.BufferInfo()
    val submittedFrames get() = frames

    private fun checkActive() {
        if (cancelled() || !surface.isValid) throw IOException("Archive playback cancelled")
    }

    private fun configure(sample: ArchiveVideoSample) {
        releaseCodec()
        checkActive()
        require(sample.key)
        val format = MediaFormat.createVideoFormat(sample.codec, sample.width, sample.height)
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 2 * KIBIBYTE * KIBIBYTE)
        format.setInteger(MediaFormat.KEY_FRAME_RATE, sample.fps)
        if (sample.codec == "video/avc") {
            require(sample.configuration.size == 2)
            format.setByteBuffer("csd-0", ByteBuffer.wrap(sample.configuration[0]))
            format.setByteBuffer("csd-1", ByteBuffer.wrap(sample.configuration[1]))
        } else {
            require(sample.codec == "video/hevc" && sample.configuration.size == HEVC_SET_COUNT)
            format.setByteBuffer("csd-0", ByteBuffer.wrap(sample.configuration.reduce { a, b -> a + b }))
        }
        val next = MediaCodec.createDecoderByType(sample.codec)
        try {
            next.configure(format, surface, null, 0)
            next.start()
            codec = next
        } finally {
            if (codec !== next) runCatching { next.release() }
        }
    }

/** Returns false when the presentation interval has been consumed. */
    fun accept(sample: ArchiveVideoSample): Boolean {
        checkActive()
        val pts = clock.next(sample.fps) ?: return false
        if (codec == null || sample.configurationChanged) configure(sample)
        val current = checkNotNull(codec)
        val deadline = SystemClock.elapsedRealtime() + FEED_TIMEOUT_MS
        while (true) {
            checkActive()
            val index = current.dequeueInputBuffer(POLL_US)
            if (index >= 0) {
                current.enqueue(index, sample.bytes, pts)
                lastPts = pts
                break
            }
            drain(current)
            if (SystemClock.elapsedRealtime() >= deadline) throw IOException("Codec input timeout")
        }
        drain(current)
        return true
    }

    private fun drain(
        current: MediaCodec,
        waitUs: Long = 0L,
    ): Boolean {
        var timeout = waitUs
        var remaining = MAX_DRAIN_FRAMES
        while (remaining-- > 0) {
            checkActive()
            val index = current.dequeueOutputBuffer(info, timeout)
            timeout = 0L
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
        val render = info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
        if (render) {
            val now = SystemClock.elapsedRealtimeNanos()
            val ptsNs =
                ArchiveNavigation.presentationDelayNs(
                    info.presentationTimeUs.coerceIn(0L, CLIP_LIMIT_US),
                    speed,
                )
            val base = baseNs ?: (now - ptsNs).also { baseNs = it }
            val target = base + ptsNs
            while (target > SystemClock.elapsedRealtimeNanos()) {
                checkActive()
                Thread.sleep(
                    ((target - SystemClock.elapsedRealtimeNanos()) / NS_PER_MS).coerceIn(1L, MAX_SLEEP_MS),
                )
            }
        }
        current.releaseOutputBuffer(index, render)
        if (render) {
            frames++
            if (frames == 1) onFrame()
        }
        return eos
    }

    fun finish() {
        val current = codec ?: return
        val deadline = SystemClock.elapsedRealtime() + EOS_TIMEOUT_MS
        while (true) {
            checkActive()
            val index = current.dequeueInputBuffer(POLL_US)
            if (index >= 0) {
                current.queueInputBuffer(index, 0, 0, lastPts + 1, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                break
            }
            drain(current)
            if (SystemClock.elapsedRealtime() >= deadline) throw IOException("Decoder EOS input timeout")
        }
        while (SystemClock.elapsedRealtime() < deadline) if (drain(current, POLL_US)) return
        throw IOException("Decoder EOS output timeout")
    }

    private fun releaseCodec() {
        val old = codec
        codec = null
        if (old != null) {
            runCatching { old.stop() }
            runCatching { old.release() }
        }
    }

    override fun close() {
        releaseCodec()
    }
}
