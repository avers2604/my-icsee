package myicsee.core
import java.security.MessageDigest
fun main() {
    val encoded = ByteArray(65536) { G711Alaw.encode((it-32768).toShort()) }
    val digest=MessageDigest.getInstance("SHA-256").digest(encoded).joinToString(""){ "%02x".format(it) }
    check(digest == "38488f6fd710f4686360edc4d38639f96c491595ef93f8eb8d62d5e07ca6ce7b") { digest }
    check(G711Alaw.encodeBlock(ShortArray(320)).all { it == 0xd5.toByte() })
    val packet = G711Alaw.talkPayload(ByteArray(320) { it.toByte() })
    check(packet.size==328)
    check(packet.copyOfRange(0,8).contentEquals(byteArrayOf(0,0,1,0xfa.toByte(),14,2,64,1)))
    check(packet.copyOfRange(8,328).contentEquals(ByteArray(320) { it.toByte() }))
    check(runCatching { G711Alaw.talkPayload(ByteArray(319)) }.isFailure)
    println("G711 A-law exhaustive reference and packet checks passed")
}
