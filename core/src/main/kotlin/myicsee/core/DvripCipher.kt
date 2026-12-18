package myicsee.core

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val BLOCK_SIZE = 16
private const val MIN_PLAIN = 3
private const val MIN_WIRE = 25
private const val PADDING_MASK = 15

/** XM legacy transport interoperability only: fixed public key, no authentication tag. */
object DvripCipher {
    private const val MAX_WIRE = 32768

    private fun cipher(mode: Int) =
        Cipher.getInstance("AES/CBC/NoPadding").apply {
            init(
                mode,
                SecretKeySpec("dashoiahfarqdasr".toByteArray(Charsets.US_ASCII), "AES"),
                IvParameterSpec(ByteArray(BLOCK_SIZE)),
            )
        }

    @JvmStatic fun encode(plain: ByteArray): ByteArray {
        require(plain.size in MIN_PLAIN..MAX_WIRE && plain.last() == 0.toByte())
        val padded = plain.copyOf((plain.size + PADDING_MASK) / BLOCK_SIZE * BLOCK_SIZE)
        val result = Base64.getEncoder().encode(cipher(Cipher.ENCRYPT_MODE).doFinal(padded)) + byteArrayOf(0)
        require(result.size <= MAX_WIRE)
        return result
    }

    @JvmStatic fun decode(wire: ByteArray): ByteArray {
        require(wire.size in MIN_WIRE..MAX_WIRE && wire.last() == 0.toByte())
        val encoded = wire.copyOf(wire.size - 1)
        val encrypted = Base64.getDecoder().decode(encoded)
        require(
            encrypted.isNotEmpty() &&
                encrypted.size % BLOCK_SIZE == 0 &&
                Base64.getEncoder().encode(encrypted).contentEquals(encoded),
        )
        val padded = cipher(Cipher.DECRYPT_MODE).doFinal(encrypted)
        var end = padded.size
        while (end > 0 && padded[end - 1] == 0.toByte()) end--
        require(end in 2 until padded.size && padded[end - 1] == 10.toByte() && padded.size - end in 1..BLOCK_SIZE)
        return padded.copyOf(end + 1)
    }
}
