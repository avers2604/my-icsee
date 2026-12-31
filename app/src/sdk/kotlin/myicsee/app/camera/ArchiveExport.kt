package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import myicsee.app.R
import java.io.File
import java.nio.ByteBuffer
import java.time.Duration
import java.time.format.DateTimeFormatter

/** Pick a region inside a single verified camera file. Never silently export the whole file. */
internal fun chooseExcerpt(
    host: Activity,
    original: SdkMediaRange,
    clip: SdkMediaRange,
    export: (ArchiveExcerpt) -> Unit,
): AlertDialog {
    require(clip.from >= original.from && clip.to <= original.to)
    require(Duration.between(original.from, original.to).seconds in 1..86400)
    val seconds = Duration.between(clip.from, clip.to).seconds.toInt()
    require(seconds in 1..86400)
    val pad = LiveLayout.dp(host, 16)
    val panel = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pad, pad, pad, pad)
    }
    fun label() = TextView(host).apply { panel.addView(this) }
    fun slider() = SeekBar(host).apply {
        minimumHeight = 3 * pad
        filterTouchesWhenObscured = true
        panel.addView(this)
    }
    val startText = label()
    val from = slider().apply { max = seconds - 1; setKeyProgressIncrement(1) }
    val endText = label()
    val length = slider().apply { max = minOf(seconds, 300) - 1; progress = minOf(29, max) }
    label().setText(R.string.arc28_range_hint)
    val clock = DateTimeFormatter.ofPattern("HH:mm:ss")
    fun read(): ArchiveExcerpt {
        val first = clip.from.plusSeconds(from.progress.toLong())
        return ArchiveExcerpt(original, first, first.plusSeconds(length.progress + 1L))
    }
    fun update() {
        length.max = minOf(300, seconds - from.progress) - 1
        length.setKeyProgressIncrement(1)
        val selected = read()
        startText.text = host.getString(R.string.arc28_from, selected.start.format(clock))
        endText.text = host.getString(R.string.arc28_to, selected.end.format(clock)) + " · ${length.progress + 1} s"
        from.contentDescription = startText.text
        length.contentDescription = endText.text
    }
    val listener = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(view: SeekBar, progress: Int, byUser: Boolean) { if (byUser) update() }
        override fun onStartTrackingTouch(view: SeekBar) = Unit
        override fun onStopTrackingTouch(view: SeekBar) = Unit
    }
    from.setOnSeekBarChangeListener(listener)
    length.setOnSeekBarChangeListener(listener)
    update()
    return AlertDialog.Builder(host).setTitle(R.string.arc28_range).setView(panel)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(R.string.sdk24m_download) { _, _ -> export(read()) }.show()
}

/** Remux locally, starting strictly inside the requested interval on an independently decodable frame. */
internal object ArchiveExport {
    private const val MAX_SAMPLE = 8 shl 20
    fun write(source: File, destination: File, clip: ArchiveExcerpt) {
        val reader = MediaExtractor()
        try {
            reader.setDataSource(source.path)
            val tracks = 0 until reader.trackCount
            val video = tracks.single { reader.getTrackFormat(it).getString(MediaFormat.KEY_MIME) in
                listOf("video/avc", "video/hevc") }
            val audio = tracks.filter { reader.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            require(audio.size <= 1)
            reader.selectTrack(video)
            val base = reader.sampleTime
            require(base >= 0L && base < 10_000_000L)
            val start = base + clip.startUs
            val limit = base + clip.endUs
            reader.seekTo(start, MediaExtractor.SEEK_TO_NEXT_SYNC)
            val first = reader.sampleTime
            require(first in start until limit && reader.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
            val mux = MediaMuxer(destination.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                val map = IntArray(reader.trackCount) { -1 }
                val format = reader.getTrackFormat(video)
                if (format.containsKey(MediaFormat.KEY_ROTATION)) mux.setOrientationHint(format.getInteger(MediaFormat.KEY_ROTATION))
                map[video] = mux.addTrack(format)
                for (id in audio) {
                    map[id] = mux.addTrack(reader.getTrackFormat(id))
                    reader.selectTrack(id)
                }
                reader.seekTo(first, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                mux.start()
                val info = MediaCodec.BufferInfo()
                var data = ByteBuffer.allocateDirect(512 * 1024)
                val last = LongArray(reader.trackCount) { -1 }
                var videoCount = 0
                var samples = 0
                while (reader.sampleTrackIndex != -1) {
                    check(++samples <= 500_000)
                    val id = reader.sampleTrackIndex
                    val pts = reader.sampleTime
                    if (pts >= limit && id == video) break
                    if (pts in first until limit) {
                        val sync = reader.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                        if (id == video && videoCount++ == 0) require(sync && pts == first)
                        val size = reader.sampleSize
                        require(size in 1..MAX_SAMPLE.toLong() && pts > last[id] && map[id] >= 0)
                        last[id] = pts
                        if (size > data.capacity()) data = ByteBuffer.allocateDirect(size.toInt())
                        data.clear()
                        require(reader.readSampleData(data, 0) == size.toInt())
                        info.set(0, size.toInt(), pts - first, if (sync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        mux.writeSampleData(map[id], data, info)
                    }
                    if (!reader.advance()) break
                }
                require(videoCount >= 2 && audio.all { last[it] >= first })
                mux.stop()
            } finally { mux.release() }
        } finally { reader.release() }
    }
}
