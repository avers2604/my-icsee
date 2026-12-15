package myicsee.core

import java.io.DataOutputStream
import java.io.File

/** Exhaustive scalar reference, no microphone, audio output or Android dependency. */
fun main(args: Array<String>) {
    require(args.size == 1)
    val path = File(args[0]); path.parentFile?.mkdirs()
    DataOutputStream(path.outputStream().buffered()).use { out ->
        for (sample in Short.MIN_VALUE.toInt()..Short.MAX_VALUE.toInt()) {
            out.writeByte(G711Alaw.encode(sample.toShort()).toInt())
        }
        for (value in 0..255) out.writeShort(G711ArchiveAudio.decode(value.toByte()).toInt())
        for (value in 0..255) out.writeShort(G711LiveAudio.decodeMuLaw(value.toByte()).toInt())
    }
    check(path.length() == 66560L)
    println("G711 Kotlin reference: 65536 A-law encode, 256 A-law decode, 256 mu-law decode values")
}
