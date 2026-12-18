package myicsee.core

import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

private const val BUFFER_SIZE = 8192
private const val HEX_RADIX = 16
private const val ID_START = 4
private const val MIN_HEADER = 8
private const val SHA256_BYTES = 32

/** Integrity check against an independently approved digest, not a model parser or license approval. */
class VerifiedModel private constructor(
    private val data: ByteBuffer,
) {
    fun buffer(): ByteBuffer = data.asReadOnlyBuffer().order(ByteOrder.nativeOrder())

    companion object {
        const val MAX_BYTES = 16 * 1024 * 1024
        private val SHA256 = Regex("[a-f0-9]{64}")

        private fun fill(
            input: InputStream,
            data: ByteBuffer,
            digest: MessageDigest,
        ): Boolean {
            val chunk = ByteArray(minOf(BUFFER_SIZE, data.capacity()))
            while (data.hasRemaining()) {
                val limit = minOf(data.remaining(), chunk.size)
                val count = input.read(chunk, 0, limit)
                if (count !in 1..limit) return false
                data.put(chunk, 0, count)
                digest.update(chunk, 0, count)
            }
            return input.read() == -1
        }

        private fun validHeader(data: ByteBuffer) =
            "TFL3".indices.all {
                data.get(ID_START + it) ==
                    "TFL3"[it].code.toByte()
            }

        /** Finite caller-owned stream. Does not open a file or run inference. */
        fun read(
            input: InputStream,
            expectedSize: Int,
            expectedSha256: String,
        ): VerifiedModel? {
            if (expectedSize !in MIN_HEADER..MAX_BYTES || !SHA256.matches(expectedSha256)) return null
            return try {
                val digest = MessageDigest.getInstance("SHA-256")
                val data = ByteBuffer.allocateDirect(expectedSize).order(ByteOrder.nativeOrder())
                val expected =
                    ByteArray(SHA256_BYTES) { expectedSha256.substring(it * 2, it * 2 + 2).toInt(HEX_RADIX).toByte() }
                if (fill(input, data, digest) &&
                    MessageDigest.isEqual(digest.digest(), expected) &&
                    validHeader(data)
                ) {
                    data.flip()
                    VerifiedModel(data.asReadOnlyBuffer())
                } else {
                    null
                }
            } catch (_: IOException) {
                null
            }
        }
    }
}
