package myicsee.app.camera
import android.media.MediaCodec
import java.io.IOException

internal fun MediaCodec.enqueue(
    index: Int,
    bytes: ByteArray,
    pts: Long,
) {
    val input = getInputBuffer(index) ?: throw IOException("Decoder input unavailable")
    input.clear()
    if (input.remaining() < bytes.size) throw IOException("Decoder input limit")
    input.put(bytes)
    queueInputBuffer(index, 0, bytes.size, pts, 0)
}
