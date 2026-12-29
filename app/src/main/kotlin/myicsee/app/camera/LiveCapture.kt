package myicsee.app.camera

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.annotation.StringRes
import myicsee.app.R
import java.io.File
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** UI-thread owner. Closing finishes the current clip, and a later tap can start a fresh session. */
internal class LiveCapture(
    private val host: Activity,
    private val videoClock: (() -> Long)? = null,
    private val changed: () -> Unit,
) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private var clip: LiveCaptureSession? = null
    private var pendingPhoto: LiveCapturePixels? = null
    private var savingPhoto = false
    val recording get() = clip?.recording == true
    val elapsedSeconds get() = clip?.elapsedSeconds ?: 0L

    fun photo(frame: CameraVideoFrame) {
        if (pendingPhoto != null || savingPhoto) return
        val source = LiveCapturePixels.create(frame, false)
        if (source == null) {
            notice(R.string.capture_unavailable)
            return
        }
        pendingPhoto = source
        source.copy(main) { image ->
            if (source === pendingPhoto) {
                pendingPhoto = null
                if (image != null) savePhoto(image) else notice(R.string.capture_unavailable)
            }
        }
    }

    private fun savePhoto(image: Bitmap) {
        savingPhoto = true
        val context = host.applicationContext
        thread(name = "MyICSee-photo") {
            val result = runCatching { LiveCaptureStore(context).image(image) }
            main.post {
                savingPhoto = false
                notice(if (result.isSuccess) R.string.capture_photo_ok else R.string.capture_photo_failed)
            }
        }
    }

    fun toggle(frame: CameraVideoFrame) {
        val current = clip
        when {
            current == null -> start(frame)
            current.recording -> current.close()
            else -> notice(R.string.capture_wait)
        }
    }

    private fun start(frame: CameraVideoFrame) {
        val source = LiveCapturePixels.create(frame, true)
        if (source == null) {
            notice(R.string.capture_unavailable)
            return
        }
        val session =
            LiveCaptureSession(host.applicationContext, source, main, changed, videoClock) { result ->
                clip = null
                notice(result)
            }
        clip = session
        notice(R.string.capture_start)
        session.start()
        changed()
    }

    private fun notice(
        @StringRes message: Int,
    ) {
        if (!host.isDestroyed && !host.isFinishing) {
            Toast.makeText(host.applicationContext, message, Toast.LENGTH_SHORT).show()
        }
    }

    override fun close() {
        pendingPhoto = null
        clip?.close()
    }
}

/** Only a completed frame schedules another copy. Slow encoders never accumulate a queue of bitmaps. */
private class LiveCaptureSession(
    private val context: Context,
    private val source: LiveCapturePixels,
    private val main: Handler,
    private val stopped: () -> Unit,
    private val videoClock: (() -> Long)?,
    private val saved: (Int) -> Unit,
) : AutoCloseable,
    Runnable {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "MyICSee-video") }
    private val deadline = Runnable { close() }
    private val startMs = SystemClock.elapsedRealtime()
    val elapsedSeconds get() = (SystemClock.elapsedRealtime() - startMs) / 1000L
    private var file: File? = null
    private var writer: LiveCaptureEncoder? = null
    private var failure = false
    private var received = false
    var recording = true
        private set

    fun start() {
        main.postDelayed(deadline, CAPTURE_LIMIT_MS)
        worker.execute {
            val ready =
                runCatching {
                    val cache = File.createTempFile("live-", ".mp4", context.cacheDir)
                    file = cache
                    val encoder = LiveCaptureEncoder(source.size)
                    writer = encoder
                    encoder.open(cache)
                }
            failure = ready.isFailure
            main.post { if (ready.isSuccess) run() else stop(true) }
        }
    }

    override fun run() {
        val now = SystemClock.elapsedRealtime()
        if (!recording) return
        val lastVideo = videoClock?.invoke() ?: now
        // Never keep encoding a frozen surface while an audio-only stream advances.
        if (now - startMs >= CAPTURE_LIMIT_MS || now - maxOf(lastVideo, startMs) > 2_500L) {
            close()
            return
        }
        source.copy(main) { bitmap ->
            if (recording) {
                if (bitmap == null) {
                    close()
                } else {
                    received = true
                    submit(bitmap, now)
                }
            }
        }
    }

    private fun submit(
        bitmap: Bitmap,
        now: Long,
    ) {
        worker.execute {
            val success = runCatching { checkNotNull(writer).frame(bitmap, now) }.isSuccess
            failure = !success
            main.post {
                if (!success) stop(true)
                if (recording) {
                    val remaining = now + CAPTURE_INTERVAL_MS - SystemClock.elapsedRealtime()
                    main.postDelayed(this, remaining.coerceAtLeast(0L))
                }
            }
        }
    }

    override fun close() = stop(false)

    private fun stop(error: Boolean) {
        if (!recording) return
        recording = false
        main.removeCallbacks(this)
        main.removeCallbacks(deadline)
        worker.execute {
            val status = runCatching { finish(error || failure) }.getOrDefault(R.string.capture_video_failed)
            main.post { saved(status) }
        }
        worker.shutdown()
        stopped()
    }

    @StringRes
    private fun finish(discard: Boolean): Int {
        val cache = file
        return try {
            val frames = writer.use { if (discard || it == null) 0 else it.finish() }
            when {
                discard || cache == null -> R.string.capture_video_failed
                !received -> R.string.capture_unavailable
                frames == 0 -> R.string.capture_short
                else -> {
                    LiveCaptureStore(context).video(cache, frames)
                    R.string.capture_video_ok
                }
            }
        } finally {
            writer = null
            file = null
            cache?.delete()
        }
    }
}
