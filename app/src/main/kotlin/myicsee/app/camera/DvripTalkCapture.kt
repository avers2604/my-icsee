package myicsee.app.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import myicsee.core.G711Alaw
import java.io.IOException

private const val SAMPLE_RATE_HZ = 8000
private const val MAX_BUFFER_BYTES = 262144
private const val MIN_BUFFER_BYTES = 2560
private const val EMPTY_READ_WAIT_MS = 5L

/** Microphone starts only after successful claim and a current permission check. */
internal class DvripTalkCapture(
    context: Context,
) : AutoCloseable {
    private val context = context.applicationContext
    private var record: AudioRecord? = null

    @Volatile private var closed = false

    @Synchronized
    @Throws(IOException::class)
    fun start() {
        if (closed || record != null) throw IOException("Microphone unavailable")
        val minimum =
            AudioRecord.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
        if (minimum !in 1..MAX_BUFFER_BYTES) throw IOException("Unsupported microphone format")
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw IOException("Microphone permission unavailable")
        }
        cameraRequest {
            val next =
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minimum, MIN_BUFFER_BYTES),
                )
            try {
                initialize(next)
                record = next
            } finally {
                if (record !== next) runCatching { next.release() }
            }
        }
    }

    private fun initialize(next: AudioRecord) {
        if (next.state != AudioRecord.STATE_INITIALIZED) throw IOException("Microphone initialization")
        next.startRecording()
        if (next.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IOException("Microphone start")
    }

    @Throws(Exception::class)
    fun nextBlock(deadline: Long): ShortArray? {
        val pcm = ShortArray(G711Alaw.SAMPLES_PER_PACKET)
        var count = 0
        var delivered = false
        try {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                throw IOException("Microphone permission unavailable")
            }
            while (count < pcm.size && !closed && SystemClock.elapsedRealtime() < deadline) {
                val n = read(pcm, count) ?: break
                if (n !in 0..pcm.size - count) throw IOException("Microphone read failed")
                count += n
                if (n == 0) Thread.sleep(EMPTY_READ_WAIT_MS)
            }
            delivered = count == pcm.size && !closed
            return if (delivered) pcm else null
        } finally {
            if (!delivered) pcm.fill(0)
        }
    }

    @Synchronized
    private fun read(
        pcm: ShortArray,
        offset: Int,
    ): Int? {
        if (closed) return null
        return record?.read(pcm, offset, pcm.size - offset, AudioRecord.READ_NON_BLOCKING)
    }

    @Synchronized
    override fun close() {
        closed = true
        val current = record ?: return
        record = null
        runCatching { current.stop() }
        runCatching { current.release() }
    }
}
