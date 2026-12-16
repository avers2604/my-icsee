package myicsee.core

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.nio.ByteOrder

fun main() {
    val bytes = byteArrayOf(8,0,0,0,84,70,76,51,1,2,3,4)
    fun hash(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it.toInt() and 255) }
    val sha = hash(bytes)
    fun load(data: ByteArray = bytes, length: Int = bytes.size, digest: String = sha) =
        VerifiedModel.read(ByteArrayInputStream(data), length, digest)
    val verified = checkNotNull(load())
    val a = verified.buffer(); val b = verified.buffer()
    check(a.isDirect && a.isReadOnly && a.order() == ByteOrder.nativeOrder())
    check(a.remaining() == bytes.size && b.remaining() == bytes.size)
    check(a.get() == bytes[0] && b.position() == 0)
    check(runCatching { b.put(0, 0) }.isFailure)
    check(load(bytes.copyOf(11)) == null)
    check(load(bytes + 0.toByte()) == null)
    check(load(bytes.copyOf().apply { this[10]=0 }) == null)
    val wrongMagic = bytes.copyOf().apply { this[4]=0 }
    check(load(wrongMagic, digest=hash(wrongMagic)) == null)
    check(load(length=7) == null)
    check(load(length=Int.MAX_VALUE) == null)
    check(load(digest="a".repeat(63)) == null)
    check(load(digest="z".repeat(64)) == null)
    check(load(digest="0".repeat(64)) == null)
    val broken = object : InputStream() {
        override fun read(): Int = throw java.io.IOException("test")
        override fun read(b: ByteArray, off: Int, len: Int): Int = 0
    }
    check(VerifiedModel.read(broken, bytes.size, sha) == null)
    val partial = object : ByteArrayInputStream(bytes) {
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b,off,minOf(len,2))
    }
    check(VerifiedModel.read(partial, bytes.size, sha) != null)
    val io = object : InputStream() { override fun read(): Int = throw java.io.IOException("test") }
    check(VerifiedModel.read(io, bytes.size, sha) == null)
    bytes.fill(0)
    check(verified.buffer().get(4) == 84.toByte())
    println("Verified model fixtures passed")
}
