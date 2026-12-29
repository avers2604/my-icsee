package myicsee.app.camera

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.OutputStream
import java.util.UUID

private const val JPEG_QUALITY = 92

/** No broad storage permission. Only a completed image or a verified MP4 becomes visible. */
internal class LiveCaptureStore(
    private val context: Context,
) {
    fun image(bitmap: Bitmap) =
        publish(false) { out ->
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out))
        }

    fun video(
        file: File,
        frames: Int,
    ) {
        ArchiveMp4Writer.validate(file, frames) {}
        publish(true) { out ->
            file.inputStream().use { check(it.copyTo(out) == file.length()) }
        }
    }

    fun replay(clip: ReplayClip) {
        val file = File.createTempFile("replay-", ".mp4", context.cacheDir)
        try {
            clip.write(file)
            publish(true) { output -> file.inputStream().use { check(it.copyTo(output) == file.length()) } }
        } finally {
            file.delete()
        }
    }

    private fun publish(
        video: Boolean,
        write: (OutputStream) -> Unit,
    ) {
        val resolver = context.contentResolver
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val collection =
            if (video) MediaStore.Video.Media.getContentUri(volume) else MediaStore.Images.Media.getContentUri(volume)
        val uri = checkNotNull(resolver.insert(collection, metadata(video)))
        var published = false
        try {
            checkNotNull(resolver.openOutputStream(uri, "w")).use(write)
            val commit = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            check(resolver.update(uri, commit, null, null) == 1)
            published = true
        } finally {
            if (!published) runCatching { resolver.delete(uri, null, null) }
        }
    }

    companion object {
        fun metadata(video: Boolean): ContentValues {
            val folder = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
            val extension = if (video) ".mp4" else ".jpg"
            return ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "MyICSee_" + UUID.randomUUID() + extension)
                put(MediaStore.MediaColumns.MIME_TYPE, if (video) "video/mp4" else "image/jpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/My iCSee")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
    }
}
