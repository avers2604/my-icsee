package myicsee.app.camera

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import myicsee.core.G711ArchiveAudio

private const val MIN_BUFFER_BYTES = 3200
private const val TRACK_BUFFER_BYTES = 6400

/** Opt-in audio. Main thread owns focus; shared lock serializes nonblocking writes and teardown. */
internal class ArchiveAudioOutput(
    context: Context,
    private val onState: (enabled: Boolean, unavailable: Boolean) -> Unit,
) : AutoCloseable {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val attributes =
        AudioAttributes
            .Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
            .build()

    @Volatile private var enabled = false

    @Volatile private var closed = false
    private var track: AudioTrack? = null
    private var focus: AudioFocusRequest? = null
    val isEnabled get() = enabled

    /** Main-thread only, called by an explicit user interaction. */
    fun toggle() {
        if (closed) return
        if (enabled) {
            disable()
            return
        }
        val am =
            manager ?: run {
                onState(false, true)
                return
            }
        val request =
            AudioFocusRequest
                .Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes)
                .setWillPauseWhenDucked(true)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener({ change ->
                    if (change != AudioManager.AUDIOFOCUS_GAIN) disable()
                }, main)
                .build()
        if (am.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            onState(false, true)
            return
        }
        focus = request
        synchronized(lock) { if (!closed) enabled = true }
        if (!enabled) abandonFocus()
        onState(enabled, closed)
    }

    private fun abandonFocus() {
        val old = focus
        focus = null
        if (old != null) runCatching { manager?.abandonAudioFocusRequest(old) }
    }

    private fun disable() {
        synchronized(lock) {
            enabled = false
            releaseTrack()
        }
        abandonFocus()
        onState(false, closed)
    }

    private fun releaseTrack() {
        val old = track
        track = null
        if (old != null) {
            runCatching { old.setVolume(0f) }
            runCatching { old.pause() }
            runCatching { old.flush() }
            runCatching { old.release() }
        }
    }

    private fun createTrack(): AudioTrack {
        val min =
            AudioTrack.getMinBufferSize(
                G711ArchiveAudio.SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
        // Reject devices requiring a larger buffer than 400 ms at 8 kHz PCM16.
        require(min in 1..TRACK_BUFFER_BYTES)
        val next =
            AudioTrack
                .Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(
                    AudioFormat
                        .Builder()
                        .setSampleRate(G711ArchiveAudio.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                ).setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(min, MIN_BUFFER_BYTES))
                .build()
        var started = false
        try {
            check(next.state == AudioTrack.STATE_INITIALIZED)
            next.play()
            started = true
            return next
        } finally {
            if (!started) runCatching { next.release() }
        }
    }

/** Decode worker: drop unwritten tail instead of blocking the video transport. */
    fun write(bytes: ByteArray) {
        if (!enabled || closed || bytes.size !in 1..G711ArchiveAudio.MAX_PACKET) return
        writePcm(G711ArchiveAudio.decodeBlock(bytes))
    }

/** Shared PCM16 output path for the explicitly enabled live diagnostic audio. */
    fun writePcm(samples: ShortArray) {
        if (!enabled || closed || samples.size !in 1..G711ArchiveAudio.MAX_PACKET) return
        var failed = false
        synchronized(lock) {
            if (!enabled || closed) return
            val written =
                runCatching {
                    val current = track ?: createTrack().also { track = it }
                    val written = current.write(samples, 0, samples.size, AudioTrack.WRITE_NON_BLOCKING)
                    if (written < 0) error("Archive audio write failed")
                }.onFailure { if (it !is RuntimeException) throw it }
            if (written.isFailure) {
                enabled = false
                closed = true
                releaseTrack()
                failed = true
            }
        }
        if (failed) {
            main.post {
                abandonFocus()
                onState(false, true)
            }
        }
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            enabled = false
            releaseTrack()
        }
        main.post {
            abandonFocus()
            onState(false, true)
        }
    }
}
