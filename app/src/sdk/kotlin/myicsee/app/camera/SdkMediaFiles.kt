package myicsee.app.camera

import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import com.lib.EUIMSG
import com.lib.FunSDK
import myicsee.app.R
import java.io.File
import kotlin.concurrent.thread

/** Only app-created paths go to the native writer. Never trust a callback path or a device file name. */
internal class SdkMediaFiles(context: Context, private val changed: () -> Unit) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var transfer: File? = null
    private var excerpt: ArchiveExcerpt? = null
    private var transferId = -1
    private var sequence = 0
    val downloading get() = transfer != null
    private var clip: File? = null
    private var handle = -1
    val recording get() = clip != null
    var finishing = false
        private set
    var takingPhoto = false
        private set

    private val limit = object : Runnable {
        override fun run() {
            val file = clip ?: return
            if (file.length() >= MAX_SIZE || file.usableSpace < RESERVE) stop()
            else main.postDelayed(this, 1000)
        }
    }
    private val timeout = Runnable { stop() }
    private val downloadTimeout = Runnable { cancelDownload(true) }
    private val watchDownload = object : Runnable {
        override fun run() {
            val file = transfer ?: return
            if (file.length() >= MAX_SIZE || file.usableSpace < RESERVE) cancelDownload(true)
            else main.postDelayed(this, 500)
        }
    }

    /** The receiver belongs to one authenticated camera session. Keep SDK file paths private. */
    fun download(receiver: Int, device: String, data: ByteArray, range: ArchiveExcerpt? = null) {
        check(!recording && !finishing && !downloading)
        check(app.cacheDir.usableSpace > RESERVE)
        if (range != null) check(app.cacheDir.usableSpace > 2 * MAX_SIZE + RESERVE)
        val file = File.createTempFile("sd-", ".mp4", app.cacheDir)
        try {
            sequence = transferSerial.incrementAndGet()
            val id = FunSDK.DevDowonLoadByFile(receiver, device, data, file.absolutePath, sequence)
            check(id >= 0)
            excerpt = range
            transferId = id
            transfer = file
            main.postDelayed(watchDownload, 500)
            main.postDelayed(downloadTimeout, 300_000)
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
    }

    fun receive(what: Int, result: Int, seq: Int?, sender: Int?) {
        if (!downloading || !matchesDownload(sequence, transferId, seq, sender)) return
        if (what !in listOf(EUIMSG.ON_FILE_DLD_COMPLETE, EUIMSG.ON_FILE_DOWNLOAD, EUIMSG.ON_FILE_DLD_POS)) return
        if (result < 0) cancelDownload(true)
        else if (what == EUIMSG.ON_FILE_DLD_COMPLETE) {
            val file = transfer ?: return
            val selection = excerpt
            clearDownload()
            finishing = true
            save(file, true, selection)
            changed()
        }
    }

    private fun clearDownload() {
        main.removeCallbacks(watchDownload)
        main.removeCallbacks(downloadTimeout)
        val id = transferId
        transfer = null
        excerpt = null
        transferId = -1
        if (id >= 0) runCatching { FunSDK.DevStopDownLoad(id) }
    }

    fun cancelDownload(failed: Boolean = false) {
        val file = transfer ?: return
        clearDownload()
        file.delete()
        if (failed) notice(R.string.sdk24m_save_error)
        changed()
    }

    fun photo(player: Int) {
        if (takingPhoto || player < 0) return
        val file = File.createTempFile("sdk-", ".jpg", app.cacheDir)
        try {
            check(FunSDK.MediaSnapImage(player, file.absolutePath, 0) >= 0)
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
        takingPhoto = true
        save(file, false)
    }

    fun start(player: Int) {
        check(!recording && !finishing && !downloading && player >= 0)
        check(app.cacheDir.usableSpace > RESERVE)
        val file = File.createTempFile("sdk-", ".mp4", app.cacheDir)
        try {
            check(FunSDK.MediaStartRecord(player, file.absolutePath, 0) >= 0)
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
        handle = player
        clip = file
        main.postDelayed(limit, 1000)
        main.postDelayed(timeout, 300_000)
    }

    fun stop() {
        val file = clip ?: return
        clip = null
        main.removeCallbacks(limit)
        main.removeCallbacks(timeout)
        val result = runCatching { FunSDK.MediaStopRecord(handle, 0) }.getOrNull()
        handle = -1
        if (result != null && result >= 0) {
            finishing = true
            save(file, true)
        } else {
            file.delete()
            notice(R.string.sdk24m_save_error)
        }
        changed()
    }

    private fun save(file: File, video: Boolean, selection: ArchiveExcerpt? = null) {
        thread(name = "SdkCapture") {
            val ok = runCatching {
                // A successful submission is asynchronous. Wait for the SDK to finalize the file.
                var previous = 0L
                var stable = false
                for (i in 1..30) {
                    Thread.sleep(100)
                    val size = file.length()
                    if (size > 0 && size == previous) {
                        stable = true
                        break
                    }
                    previous = size
                }
                check(stable)
                if (selection != null) {
                    check(video && file.length() in 1..MAX_SIZE)
                    val output = File.createTempFile("excerpt-", ".mp4", app.cacheDir)
                    try {
                        ArchiveExport.write(file, output, selection)
                        publishVideo(output)
                    } finally { output.delete() }
                } else if (video) publishVideo(file) else publishPhoto(file)
            }.isSuccess
            file.delete()
            main.post {
                if (video) finishing = false else takingPhoto = false
                notice(when {
                    !ok -> R.string.sdk24m_save_error
                    video -> R.string.capture_video_ok
                    else -> R.string.capture_photo_ok
                })
                changed()
            }
        }
    }

    private fun notice(id: Int) = Toast.makeText(app, id, Toast.LENGTH_SHORT).show()

    private fun publishPhoto(file: File) {
        check(file.length() in 1..(24L shl 20))
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        check(bounds.outWidth in 1..8192 && bounds.outHeight in 1..8192)
        check(bounds.outWidth.toLong() * bounds.outHeight <= 16_000_000)
        val bitmap = checkNotNull(BitmapFactory.decodeFile(file.path))
        try {
            // Re-encode without vendor EXIF or other metadata.
            LiveCaptureStore(app).image(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    private fun publishVideo(file: File) {
        val size = file.length()
        check(size in 1..MAX_SIZE)
        val info = MediaMetadataRetriever()
        try {
            info.setDataSource(file.path)
            check(info.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE) == "video/mp4")
            check((info.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) > 0)
        } finally {
            info.release()
        }
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            val index = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) in setOf("video/avc", "video/hevc")
            }
            extractor.selectTrack(index)
            check(extractor.sampleSize > 0)
        } finally {
            extractor.release()
        }
        val resolver = app.contentResolver
        val uri = checkNotNull(resolver.insert(
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            LiveCaptureStore.metadata(true),
        ))
        var published = false
        try {
            checkNotNull(resolver.openOutputStream(uri, "w")).use { out ->
                file.inputStream().use { check(it.copyTo(out) == size) }
            }
            val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            check(resolver.update(uri, values, null, null) == 1)
            published = true
        } finally {
            if (!published) runCatching { resolver.delete(uri, null, null) }
        }
    }

    companion object {
        private val transferSerial = java.util.concurrent.atomic.AtomicInteger(24_000)
        // Some firmwares omit a sequence. An explicit stale sequence can never match a reused handle.
        fun matchesDownload(sequence: Int, handle: Int, seq: Int?, sender: Int?): Boolean =
            if (seq != null && seq != 0) seq == sequence else handle > 0 && sender == handle

        private const val MAX_SIZE = 256L shl 20
        private const val RESERVE = MAX_SIZE + (48L shl 20)
    }
}
