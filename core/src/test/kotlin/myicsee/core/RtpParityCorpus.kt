package myicsee.core

import java.io.File
import java.nio.ByteBuffer
import kotlin.random.Random

/** Host-only reference corpus for the isolated Rust parser experiment. */
fun main(args: Array<String>) {
    require(args.size == 1)
    val random = Random(1301)
    val hex = "0123456789abcdef"
    fun ByteArray.hexString(): String = buildString(size * 2) {
        for (byte in this@hexString) {
            val n = byte.toInt() and 255
            append(hex[n ushr 4]); append(hex[n and 15])
        }
    }
    fun packet(payloadSize: Int, csrc: Int, extension: Int?, padding: Int): ByteArray {
        val raw = random.nextBytes(12 + csrc * 4 + (extension?.let { 4 + it * 4 } ?: 0) + payloadSize + padding)
        raw[0] = (128 or csrc or (if (extension != null) 16 else 0) or (if (padding > 0) 32 else 0)).toByte()
        raw[1] = (96 or if (random.nextBoolean()) 128 else 0).toByte()
        ByteBuffer.wrap(raw).putInt(8, 7)
        if (extension != null) ByteBuffer.wrap(raw).putShort(12 + csrc * 4 + 2, extension.toShort())
        if (padding > 0) raw[raw.lastIndex] = padding.toByte()
        return raw
    }
    val file = File(args[0]); file.parentFile?.mkdirs()
    var count = 0
    var accepted = 0
    file.bufferedWriter().use { out ->
        fun emit(raw: ByteArray, pt: Int = 96, ssrc: Long = 7L) {
            val result = HevcRtpPacket.parse(raw, pt, ssrc)
            val view = RtpPayloadView.parse(raw, pt, ssrc)
            check((result == null) == (view == null)) { "Admission mismatch at case $count" }
            if (result != null && view != null) {
                check(result.sequence == view.sequence && result.timestamp == view.timestamp && result.marker == view.marker)
                check(result.payload.size == view.size)
                check(result.payload.indices.all { result.payload[it] == view[it] })
            }
            val expected = if (result == null) "reject" else {
                accepted++
                "${result.sequence},${result.timestamp},${if (result.marker) 1 else 0},${result.payload.hexString()}"
            }
            out.appendLine("$pt\t$ssrc\t${raw.hexString()}\t$expected")
            count++
        }
        for (size in listOf(0, 1, 2, 320, 1400, 65523, 65524)) emit(packet(size, 0, null, 0))
        for (csrc in listOf(0, 1, 15)) for (extension in listOf(null, 0, 1, 16)) for (padding in listOf(0, 1, 255)) {
            val valid = packet(32, csrc, extension, padding)
            emit(valid); emit(valid, 128); emit(valid, 96, -1); emit(valid, 96, 8)
            emit(valid, 96, 0x100000000L)
            emit(valid.copyOf(12)); emit(valid.copyOf(13))
        }
        repeat(3000) {
            val seed = packet(random.nextInt(2, 1401), random.nextInt(0, 16), if (random.nextBoolean()) random.nextInt(0, 9) else null, random.nextInt(0, 17))
            val raw = when (it % 5) {
                0 -> seed
                1 -> seed.copyOf(random.nextInt(seed.size + 1))
                2 -> seed.copyOf().apply { repeat(4) { this[random.nextInt(size)] = random.nextInt(256).toByte() } }
                3 -> seed + random.nextBytes(random.nextInt(0, 65))
                else -> random.nextBytes(random.nextInt(0, 257))
            }
            emit(raw)
        }
    }
    check(count == 3259 && accepted in 1 until count)
    println("Kotlin reference and borrowed view: $count cases, $accepted accepted; all match")
}
