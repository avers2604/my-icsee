package myicsee.app.camera

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.SparseArray
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import java.io.File
import java.nio.ByteBuffer
import java.util.ArrayDeque

/** An encoded access unit, copied before its buffer changes ownership. Timestamps are in the player clock. */
internal data class ReplayUnit(val data: ByteArray, val us: Long, val key: Boolean, val sound: Boolean = false)

/** Keep whole GOPs. Never publish a clip starting in the middle of a prediction chain. */
internal class ReplayWindow(private val byteLimit: Int = 16 * 1024 * 1024) {
    private val video = ArrayDeque<ReplayUnit>()
    private val audio = ArrayDeque<ReplayUnit>()
    private var bytes = 0

    fun clear() {
        video.clear()
        audio.clear()
        bytes = 0
    }

    fun clearAudio() {
        while (audio.isNotEmpty()) bytes -= audio.removeFirst().data.size
    }

    fun add(unit: ReplayUnit, seconds: Int) {
        if (unit.data.isEmpty() || seconds !in 1..30) return
        if (unit.sound) {
            if (video.isEmpty() || unit.us < video.first.us || audio.isNotEmpty() && unit.us <= audio.last.us) return
            audio.add(unit)
        } else {
            if (video.isNotEmpty() && (unit.us <= video.last.us || unit.us - video.last.us > 3_000_000L)) clear()
            if (video.isEmpty() && !unit.key) return
            video.add(unit)
        }
        bytes += unit.data.size
        while (video.isNotEmpty() && (bytes > byteLimit || video.size + audio.size > 4096 ||
                video.last.us - video.first.us > seconds * 1_000_000L)) {
            do {
                bytes -= video.removeFirst().data.size
            } while (video.isNotEmpty() && !video.first.key)
            while (audio.isNotEmpty() && (video.isEmpty() || audio.first.us < video.first.us)) {
                bytes -= audio.removeFirst().data.size
            }
        }
    }

    fun snapshot(includeAudio: Boolean = true): List<ReplayUnit> {
        if (video.size < 2) return emptyList()
        if (!includeAudio || audio.isEmpty()) return video.toList()
        // Both queues are strictly increasing. Preserve video priority at equal timestamps
        // and leave any audio beyond the last frame for a later snapshot.
        val result = ArrayList<ReplayUnit>(video.size + audio.size)
        val sound = audio.iterator()
        var sample: ReplayUnit? = sound.next()
        for (frame in video) {
            while (sample != null && sample.us < frame.us) {
                if (sample.us >= video.first.us) result.add(sample)
                sample = if (sound.hasNext()) sound.next() else null
            }
            result.add(frame)
        }
        if (sample != null && sample.us == video.last.us) result.add(sample)
        return result
    }

    // Reference identity rejects a decoder restart even when timestamps are reused.
    fun marker(): ReplayUnit? = video.peekLast()
    fun spans(marker: ReplayUnit): Boolean =
        video.size >= 2 && video.last !== marker && video.any { it === marker }

    val duration get() = if (video.size < 2) 0 else ((video.last.us - video.first.us) / 1_000_000).toInt()
}

internal fun isRandomAccess(bytes: ByteArray, hevc: Boolean): Boolean {
    var zeros = 0
    for (i in 0 until bytes.lastIndex) {
        val n = bytes[i].toInt() and 255
        if (n == 1 && zeros >= 2) {
            val header = bytes[i + 1].toInt() and 255
            if (hevc) {
                val type = (header ushr 1) and 63
                if (type <= 31) return type in 16..21
            } else {
                val type = header and 31
                if (type in 1..5) return type == 5
            }
        }
        zeros = if (n == 0) zeros + 1 else 0
    }
    return false
}

internal class EncodedReplay {
    private val window = ReplayWindow()
    private var video: Format? = null
    private var audio: Format? = null
    @Volatile var seconds = 0
        private set
    @Volatile var withAudio = false
        private set

    @Synchronized fun enable(duration: Int, sound: Boolean) {
        reset()
        withAudio = sound
        seconds = duration.takeIf { it == 10 || it == 30 } ?: 0
    }
    @Synchronized fun reset() {
        window.clear()
        video = null
        audio = null
    }
    @OptIn(markerClass = [UnstableApi::class])
    @Synchronized fun accept(format: Format, data: ByteArray, us: Long, sound: Boolean) {
        if (seconds == 0 || sound && !withAudio) return
        if (sound) {
            if (video == null || format.sampleMimeType != "audio/mp4a-latm" || format.initializationData.isEmpty()) return
            if (audio != null && audio != format) window.clearAudio()
            audio = format
        } else {
            if (video != format) {
                reset()
                video = format
            }
        }
        val key = !sound && isRandomAccess(data, format.sampleMimeType == "video/hevc")
        window.add(ReplayUnit(data, us, key, sound), seconds)
    }
    @Synchronized fun marker() = window.marker()
    @Synchronized fun eventClip(marker: ReplayUnit): ReplayClip? =
        if (window.spans(marker)) snapshot(includeAudio = false) else null

    @Synchronized fun duration() = window.duration
    @Synchronized fun snapshot(includeAudio: Boolean = withAudio): ReplayClip? {
        val v = video ?: return null
        val samples = window.snapshot(includeAudio && withAudio)
        if (samples.isEmpty()) return null
        return ReplayClip(v, audio.takeIf { includeAudio && withAudio }, samples)
    }
}

/** Media3 owns this buffer. Read a duplicate without changing the decoder's position, limit or data. */
@OptIn(markerClass = [UnstableApi::class])
internal class ReplayAdapter(
    private val base: MediaCodecAdapter, private val format: Format, private val capture: EncodedReplay,
) : MediaCodecAdapter by base {
    private val sound = format.sampleMimeType == "audio/mp4a-latm"
    // Reuse key/value storage. The codec can expose multiple outstanding input slots,
    // including the one acquired just before the user turned on replay.
    private val owned = SparseArray<ByteBuffer>(2)
    override fun getInputBuffer(index: Int): ByteBuffer? =
        base.getInputBuffer(index)?.also { owned.put(index, it) }

    override fun queueInputBuffer(index: Int, offset: Int, size: Int, presentationTimeUs: Long, flags: Int) {
        val input = owned.get(index)
        owned.remove(index)
        if (capture.seconds > 0 && (!sound || capture.withAudio) &&
            flags and (MediaCodec.BUFFER_FLAG_CODEC_CONFIG or MediaCodec.BUFFER_FLAG_END_OF_STREAM) == 0) {
            try {
                if (input != null && size in 1..(2 * 1024 * 1024) && offset >= 0 && offset <= input.capacity() - size) {
                    val bytes = ByteArray(size)
                    val view = input.duplicate()
                    view.clear()
                    view.position(offset)
                    view.get(bytes)
                    capture.accept(format, bytes, presentationTimeUs, sound)
                } else if (size > 0) capture.reset()
            } catch (_: RuntimeException) {
                capture.reset()
            }
        }
        base.queueInputBuffer(index, offset, size, presentationTimeUs, flags)
    }

    override fun flush() {
        owned.clear()
        if (!sound) capture.reset()
        base.flush()
    }

    override fun release() {
        owned.clear()
        if (!sound) capture.reset()
        base.release()
    }
}

internal class ReplayClip(
    private val video: Format,
    private val audio: Format?,
    private val samples: List<ReplayUnit>,
) {
    val hasAudio = audio != null && samples.any { it.sound }
    @OptIn(markerClass = [UnstableApi::class])
    private fun track(f: Format, sound: Boolean): MediaFormat {
        val mime = requireNotNull(f.sampleMimeType)
        val output = if (sound) MediaFormat.createAudioFormat(mime, f.sampleRate, f.channelCount)
            else MediaFormat.createVideoFormat(mime, f.width, f.height)
        require(f.initializationData.isNotEmpty())
        val csd = if (mime == "video/hevc") {
            listOf(f.initializationData.reduce { a, b -> a + b })
        } else f.initializationData
        csd.forEachIndexed { index, bytes ->
            output.setByteBuffer("csd-$index", ByteBuffer.wrap(bytes))
        }
        return output
    }
    fun write(file: File) {
        val start = samples.first().us
        val mux = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            val v = mux.addTrack(track(video, false))
            val a = if (hasAudio) mux.addTrack(track(checkNotNull(audio), true)) else -1
            mux.start()
            val info = MediaCodec.BufferInfo()
            for (unit in samples) {
                if (unit.sound && !hasAudio) continue
                info.set(0, unit.data.size, unit.us - start, if (unit.key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                mux.writeSampleData(if (unit.sound) a else v, ByteBuffer.wrap(unit.data), info)
            }
            mux.stop()
        } finally {
            mux.release()
        }
        val expected = samples.count { !it.sound }
        if (!hasAudio) {
            ArchiveMp4Writer.validate(file, expected) {}
            return
        }
        require(file.length() in 1..(20L * 1024 * 1024))
        val checkFile = MediaExtractor()
        try {
            checkFile.setDataSource(file.absolutePath)
            require(checkFile.trackCount == 2)
            val buffer = ByteBuffer.allocate(2 * 1024 * 1024)
            for (index in 0..1) {
                val track = checkFile.getTrackFormat(index)
                val mime = track.getString(MediaFormat.KEY_MIME)
                val sound = mime == "audio/mp4a-latm"
                require(mime == if (index == 0) video.sampleMimeType else "audio/mp4a-latm")
                require(track.containsKey("csd-0"))
                checkFile.selectTrack(index)
                checkFile.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                var n = 0
                var last = -1L
                while (checkFile.sampleTrackIndex == index) {
                    if (n == 0 && !sound) require(checkFile.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                    require(checkFile.sampleTime > last && checkFile.sampleTime in 0..31_000_000L)
                    require(checkFile.sampleSize in 1..buffer.capacity().toLong())
                    buffer.clear()
                    require(checkFile.readSampleData(buffer, 0) > 0)
                    last = checkFile.sampleTime
                    n++
                    if (!checkFile.advance()) break
                }
                require(n == if (sound) samples.size - expected else expected)
                checkFile.unselectTrack(index)
            }
        } finally {
            checkFile.release()
        }
    }
}
