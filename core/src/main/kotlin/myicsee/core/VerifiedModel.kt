package myicsee.core

import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Integrity check against an independently approved digest, not a model parser or license approval. */
class VerifiedModel private constructor(private val data: ByteBuffer) {
    fun buffer(): ByteBuffer = data.asReadOnlyBuffer().order(ByteOrder.nativeOrder())

    companion object {
        const val MAX_BYTES = 16 * 1024 * 1024
        private val SHA256 = Regex("[a-f0-9]{64}")

        /** Borrowed finite local stream; owner closes it. No path, URL, or interpreter access. */
        fun read(input: InputStream, expectedSize: Int, expectedSha256: String): VerifiedModel? {
            if (expectedSize !in 8..MAX_BYTES || !SHA256.matches(expectedSha256)) return null
            return try {
                val digest = MessageDigest.getInstance("SHA-256")
                val data = ByteBuffer.allocateDirect(expectedSize).order(ByteOrder.nativeOrder())
                val chunk = ByteArray(minOf(8192, expectedSize))
                while (data.hasRemaining()) {
                    val limit = minOf(data.remaining(), chunk.size)
                    val count = input.read(chunk, 0, limit)
                    if (count !in 1..limit) return null
                    data.put(chunk, 0, count)
                    digest.update(chunk, 0, count)
                }
                if (input.read() != -1) return null
                val expected = ByteArray(32) { expectedSha256.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
                if (!MessageDigest.isEqual(digest.digest(), expected)) return null
                if (data.get(4) != 84.toByte() || data.get(5) != 70.toByte() ||
                    data.get(6) != 76.toByte() || data.get(7) != 51.toByte()) return null
                data.flip()
                VerifiedModel(data.asReadOnlyBuffer())
            } catch (_: IOException) {
                null
            }
        }
    }
}
