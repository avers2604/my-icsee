package myicsee.app.camera

import android.content.ContentResolver
import android.graphics.ImageDecoder
import android.net.Uri
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.nio.ByteBuffer

/** The system picker grants read access to a single image. Decode off the main thread. */
internal object CloudQr {
    private const val MAX_BYTES = 12 * 1024 * 1024
    private const val MAX_EDGE = 1600
    private const val MAX_SOURCE_EDGE = 16384

    fun read(
        resolver: ContentResolver,
        uri: Uri,
    ): String? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
        return try {
            val encoded = resolver.openInputStream(uri)?.use(::readBounded) ?: return null
            try {
                parse(encoded)
            } finally {
                encoded.fill(0)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readBounded(input: java.io.InputStream): ByteArray {
        val data = java.io.ByteArrayOutputStream()
        val block = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(block)
            if (count < 0) break
            require(count > 0 && data.size() + count <= MAX_BYTES)
            data.write(block, 0, count)
        }
        return data.toByteArray()
    }

    private fun parse(encoded: ByteArray): String? {
        val image =
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(encoded))) { decoder, info, _ ->
                val longest = maxOf(info.size.width, info.size.height)
                require(longest in 1..MAX_SOURCE_EDGE)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize((longest + MAX_EDGE - 1) / MAX_EDGE)
            }
        val pixels = IntArray(image.width * image.height)
        return try {
            image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
            decode(pixels, image.width, image.height)
        } finally {
            pixels.fill(0)
            image.recycle()
        }
    }

    fun decode(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): String? {
        if (width !in 1..MAX_EDGE || height !in 1..MAX_EDGE || pixels.size != width * height) return null
        val source = RGBLuminanceSource(width, height, pixels)
        val hints = mapOf(DecodeHintType.TRY_HARDER to true)
        for (frame in listOf(source, source.invert())) {
            try {
                val result = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(frame)), hints)
                return XmSerial.fromQr(result.text)
            } catch (_: ReaderException) {
                // Inverted QR codes can appear in screenshots taken in dark mode.
            }
        }
        return null
    }
}
