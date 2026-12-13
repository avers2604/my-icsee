package myicsee.core

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** XM legacy transport interoperability only: fixed public key, no authentication tag. */
object DvripCipher {
    private const val MAX_WIRE = 32768
    private fun cipher(mode: Int) = Cipher.getInstance("AES/CBC/NoPadding").apply {
        init(mode, SecretKeySpec("dashoiahfarqdasr".toByteArray(Charsets.US_ASCII), "AES"), IvParameterSpec(ByteArray(16)))
    }
    @JvmStatic fun encode(plain: ByteArray): ByteArray {
        require(plain.size in 3..MAX_WIRE && plain.last() == 0.toByte())
        val padded = plain.copyOf((plain.size + 15) / 16 * 16)
        val result = Base64.getEncoder().encode(cipher(Cipher.ENCRYPT_MODE).doFinal(padded)) + byteArrayOf(0)
        require(result.size <= MAX_WIRE)
        return result
    }
    @JvmStatic fun decode(wire: ByteArray): ByteArray {
        require(wire.size in 25..MAX_WIRE && wire.last() == 0.toByte())
        val encoded = wire.copyOf(wire.size - 1)
        val encrypted = Base64.getDecoder().decode(encoded)
        require(encrypted.isNotEmpty() && encrypted.size % 16 == 0 && Base64.getEncoder().encode(encrypted).contentEquals(encoded))
        val padded = cipher(Cipher.DECRYPT_MODE).doFinal(encrypted)
        var end = padded.size
        while (end > 0 && padded[end - 1] == 0.toByte()) end--
        require(end in 2 until padded.size && padded[end - 1] == 10.toByte() && padded.size - end in 1..16)
        return padded.copyOf(end + 1)
    }
}
