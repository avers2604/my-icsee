package myicsee.app.camera

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import java.io.File
import java.nio.ByteBuffer

private const val AVC_RATE = 1_800_000
private const val IO_TIMEOUT_US = 25_000L
private const val INPUT_BUDGET_MS = 1_500L
private const val DRAIN_BUDGET_MS = 2_500L
private const val MILLION = 1_000_000L
private const val MICROS = 1000L
private const val SAMPLE_LIMIT_BYTES = 24 * 1024 * 1024
internal const val CAPTURE_FPS = 10
internal const val CAPTURE_LIMIT_MS = 60_000L
internal const val CAPTURE_INTERVAL_MS = 1000L / CAPTURE_FPS

/** Monotone timestamps follow elapsed time rather than making a slow phone play in fast motion. */
internal class CaptureClock {
    private var first = -1L
    var lastUs = -1L
        private set

    fun sample(nowMs: Long): Long? {
        if (first < 0) first = nowMs
        val pts = (nowMs - first) * MICROS
        if (pts <= lastUs || pts > (CAPTURE_LIMIT_MS - CAPTURE_INTERVAL_MS) * MICROS) return null
        lastUs = pts
        return pts
    }

    fun end() = (lastUs + MILLION / CAPTURE_FPS).coerceAtMost(CAPTURE_LIMIT_MS * MICROS)
}

/** Used only on the capture executor. No RTSP socket, microphone or additional decoder. */
internal class LiveCaptureEncoder(
    private val size: LiveCaptureSize,
) : AutoCloseable {
    private val clock = CaptureClock()
    private val converter = LiveCaptureYuv(size)
    private var codec: MediaCodec? = null
    private var output: LiveCaptureMuxer? = null

    fun open(file: File) {
        val format =
            MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, size.width, size.height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_NTSC)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                setInteger(MediaFormat.KEY_BIT_RATE, AVC_RATE)
                setInteger(MediaFormat.KEY_FRAME_RATE, CAPTURE_FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec = encoder
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()
        output = LiveCaptureMuxer(file)
    }

    fun frame(
        bitmap: Bitmap,
        timestampMs: Long,
    ) {
        val pts = clock.sample(timestampMs) ?: return
        val encoder = checkNotNull(codec)
        val index = input(encoder)
        // The codec invalidates the image and all its planes when this input is queued.
        converter.write(bitmap, checkNotNull(encoder.getInputImage(index)))
        encoder.queueInputBuffer(index, 0, size.pixels + size.pixels / 2, pts, 0)
        checkNotNull(output).drain(encoder, false)
    }

    private fun input(encoder: MediaCodec): Int {
        val deadline = SystemClock.elapsedRealtime() + INPUT_BUDGET_MS
        var index: Int
        do {
            check(SystemClock.elapsedRealtime() < deadline)
            checkNotNull(output).drain(encoder, false)
            index = encoder.dequeueInputBuffer(IO_TIMEOUT_US)
        } while (index < 0)
        return index
    }

    fun finish(): Int {
        if (clock.lastUs <= 0L) return 0
        val encoder = checkNotNull(codec)
        val muxer = checkNotNull(output)
        encoder.queueInputBuffer(input(encoder), 0, 0, clock.end(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        muxer.drain(encoder, true)
        return muxer.finish(clock.end())
    }

    override fun close() {
        codec?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        codec = null
        output?.close()
        output = null
    }
}

private class LiveCaptureMuxer(
    file: File,
) : AutoCloseable {
    private val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var track = -1
    private var bytes = 0
    private var frames = 0
    private val info = MediaCodec.BufferInfo()

    fun drain(
        codec: MediaCodec,
        ending: Boolean,
    ) {
        val deadline = SystemClock.elapsedRealtime() + DRAIN_BUDGET_MS
        val timeout = if (ending) IO_TIMEOUT_US else 0L
        var complete = false
        while (!complete) {
            check(SystemClock.elapsedRealtime() < deadline)
            val index = codec.dequeueOutputBuffer(info, timeout)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> complete = !ending
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> start(codec.outputFormat)
                index >= 0 -> {
                    complete = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    info.flags = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()
                    write(codec, index)
                }
            }
        }
    }

    private fun start(format: MediaFormat) {
        check(track < 0)
        track = muxer.addTrack(format)
        muxer.start()
    }

    private fun write(
        codec: MediaCodec,
        index: Int,
    ) {
        try {
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                check(track >= 0 && info.size <= SAMPLE_LIMIT_BYTES - bytes)
                val data = checkNotNull(codec.getOutputBuffer(index))
                muxer.writeSampleData(track, data, info)
                bytes += info.size
                frames++
            }
        } finally {
            codec.releaseOutputBuffer(index, false)
        }
    }

    fun finish(endUs: Long): Int {
        check(track >= 0 && frames >= 2)
        // Explicit final duration avoids extrapolating a long inter-frame delay past 60 seconds.
        info.set(0, 0, endUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        muxer.writeSampleData(track, ByteBuffer.allocateDirect(1), info)
        muxer.stop()
        track = -1
        return frames
    }

    override fun close() {
        if (track >= 0) runCatching { muxer.stop() }
        runCatching { muxer.release() }
    }
}
