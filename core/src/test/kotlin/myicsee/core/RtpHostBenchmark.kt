package myicsee.core

import java.nio.ByteBuffer

private const val PACKETS = 64
private const val ROUNDS = 32
private const val WARMUP = 5
private const val SAMPLES = 21
@Volatile private var retained: Array<*>? = null

private fun fixtures(size: Int): List<ByteArray> = List(PACKETS) { index ->
    ByteArray(12 + size).apply {
        this[0] = 128.toByte()
        this[1] = ((if (index % 8 == 0) 97 else 96) or (if (index % 2 == 0) 128 else 0)).toByte()
        ByteBuffer.wrap(this).putShort(2, index.toShort()).putInt(4, index * 9000 + 123).putInt(8, 7)
        for (j in 0 until size) this[12 + j] = (index * 17 + j * 31).toByte()
    }
}

private fun batch(packets: List<ByteArray>): Pair<Int, Long> {
    val slots = arrayOfNulls<HevcRtpPacket>(PACKETS)
    var accepted = 0
    var checksum = 0L
    repeat(ROUNDS) {
        for (index in packets.indices) {
            val p = HevcRtpPacket.parse(packets[index], 96, 7L)
            slots[index] = p
            if (p != null) {
                accepted++
                checksum += p.sequence.toLong() + p.timestamp + (if (p.marker) 1 else 0) + p.payload.size +
                    (p.payload.first().toInt() and 255) + (p.payload.last().toInt() and 255)
            }
        }
        // Make the last batch of copied results observable outside this function.
        retained = slots
    }
    return accepted to checksum
}

private fun borrowedBatch(packets: List<ByteArray>): Pair<Int, Long> {
    val slots = arrayOfNulls<RtpPayloadView>(PACKETS)
    var accepted = 0
    var checksum = 0L
    repeat(ROUNDS) {
        for (index in packets.indices) {
            val p = RtpPayloadView.parse(packets[index], 96, 7L)
            slots[index] = p
            if (p != null) {
                accepted++
                checksum += p.sequence.toLong() + p.timestamp + (if (p.marker) 1 else 0) + p.size +
                    (p[0].toInt() and 255) + (p[p.size - 1].toInt() and 255)
            }
        }
        retained = slots
    }
    return accepted to checksum
}

/** Host microbenchmark only; excludes corpus creation and report output from timing. */
fun main() {
    for (size in listOf(320, 1400, 16384)) {
        val packets = fixtures(size)
        val expected = batch(packets)
        check(expected.first == 56 * ROUNDS && borrowedBatch(packets) == expected)
        val modes = listOf("kotlin-copy" to ::batch, "kotlin-borrow" to ::borrowedBatch)
        for ((_, run) in modes) repeat(WARMUP) { check(run(packets) == expected) }
        val timings = modes.associate { it.first to LongArray(SAMPLES) }
        repeat(SAMPLES) { sample ->
            // Alternate order to reduce systematic first/second-mode bias.
            for ((mode, run) in if (sample % 2 == 0) modes else modes.reversed()) {
                val start = System.nanoTime()
                val result = run(packets)
                val nanos = System.nanoTime() - start
                check(result == expected && nanos > 0)
                timings.getValue(mode)[sample] = nanos
            }
        }
        for ((mode, samples) in timings) {
            println(listOf(mode, size, PACKETS * ROUNDS, expected.first, expected.second, samples.joinToString(",")).joinToString("\t"))
        }
    }
    retained = null
}
