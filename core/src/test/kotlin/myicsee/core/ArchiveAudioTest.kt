package myicsee.core
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
fun main() {
    val bytes=ByteArray(256){it.toByte()}
    val pcm=G711ArchiveAudio.decodeBlock(bytes)
    val raw=ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN)
    pcm.forEach{raw.putShort(it)}
    val sha=MessageDigest.getInstance("SHA-256").digest(raw.array()).joinToString(""){ "%02x".format(it) }
    check(sha=="e04788d110e58ff8c70c93b8480190d973e3b67876b6119abbaec766cc75c174") { sha }
    check(G711ArchiveAudio.decode(0xd5.toByte())==8.toShort())
    check(G711ArchiveAudio.decode(0x55.toByte())==(-8).toShort())
    check(pcm.size==256)
    check(G711ArchiveAudio.decodeBlock(ByteArray(320){0xd5.toByte()}).all{it==8.toShort()})
    check(G711ArchiveAudio.decodeBlock(ByteArray(4096)).size==4096)
    check(runCatching{G711ArchiveAudio.decodeBlock(ByteArray(0))}.isFailure)
    check(runCatching{G711ArchiveAudio.decodeBlock(ByteArray(4097))}.isFailure)
    println("Archive A-law: 8 checks passed (all 256 codewords compared to reference)")
}
