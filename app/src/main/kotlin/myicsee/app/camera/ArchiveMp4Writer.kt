package myicsee.app.camera

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import myicsee.core.ArchiveVideoSample
import java.io.File
import java.nio.ByteBuffer

private const val EXPORT_LIMIT_MIB = 70L
private const val HEVC_SET_COUNT = 3
private const val KIBIBYTE = 1024
private const val MAX_CLIP_US = 60_000_000L

/** Incremental video-only remux. Never publishes the private temporary file directly. */
internal class ArchiveMp4Writer(
    file: File,
) : AutoCloseable {
    private var muxer: MediaMuxer? = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var track = -1
    private var started = false
    private var finished = false
    private var count = 0
    val frames get() = count

    fun write(
        sample: ArchiveVideoSample,
        pts: Long,
    ) {
        val writer = checkNotNull(muxer)
        check(!finished)
        if (!started) {
            require(sample.key)
            val format = MediaFormat.createVideoFormat(sample.codec, sample.width, sample.height)
            format.setInteger(MediaFormat.KEY_FRAME_RATE, sample.fps)
            if (sample.codec == "video/avc") {
                require(sample.configuration.size == 2)
                format.setByteBuffer("csd-0", ByteBuffer.wrap(sample.configuration[0]))
                format.setByteBuffer("csd-1", ByteBuffer.wrap(sample.configuration[1]))
            } else {
                require(sample.codec == "video/hevc" && sample.configuration.size == HEVC_SET_COUNT)
                format.setByteBuffer("csd-0", ByteBuffer.wrap(sample.configuration.reduce { a, b -> a + b }))
            }
            track = writer.addTrack(format)
            writer.start()
            started = true
        }
        val info =
            MediaCodec.BufferInfo().apply {
                set(0, sample.bytes.size, pts, if (sample.key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            }
        writer.writeSampleData(track, ByteBuffer.wrap(sample.bytes), info)
        count++
    }

    fun finish() {
        check(started && count > 0 && !finished)
        checkNotNull(muxer).stop()
        finished = true
        started = false
    }

    override fun close() {
        val writer = muxer
        muxer = null
        if (writer != null) {
            if (started) runCatching { writer.stop() }
            writer.release()
        }
    }

    companion object {
        fun validate(
            file: File,
            expected: Int,
            checkActive: () -> Unit,
        ) {
            require(expected > 0 && file.length() in 1..(EXPORT_LIMIT_MIB * KIBIBYTE * KIBIBYTE))
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file.absolutePath)
                require(extractor.trackCount == 1)
                val format = extractor.getTrackFormat(0)
                require(
                    format.getString(MediaFormat.KEY_MIME) in setOf("video/avc", "video/hevc") &&
                        format.containsKey("csd-0"),
                )
                extractor.selectTrack(0)
                var count = 0
                var last = -1L
                val buffer = ByteBuffer.allocate(2 * KIBIBYTE * KIBIBYTE)
                while (extractor.sampleTrackIndex >= 0) {
                    checkActive()
                    require(count < expected && extractor.sampleTrackIndex == 0)
                    val pts = extractor.sampleTime
                    require(pts > last && pts in 0 until MAX_CLIP_US)
                    if (count == 0) require(extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                    require(extractor.sampleSize in 1..buffer.capacity().toLong())
                    buffer.clear()
                    require(extractor.readSampleData(buffer, 0) > 0)
                    count++
                    last = pts
                    if (!extractor.advance()) break
                }
                require(count == expected)
            } finally {
                extractor.release()
            }
        }
    }
}
