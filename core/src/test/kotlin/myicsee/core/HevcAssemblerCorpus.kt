package myicsee.core

import java.io.File
import kotlin.random.Random

/** Synthetic, stateful reference from the production Kotlin HEVC assembler. */
fun main(args: Array<String>) {
    require(args.size == 1)
    val output = File(args[0]); output.parentFile?.mkdirs()
    val random = Random(1307)
    val digits = "0123456789abcdef"
    fun ByteArray.hex(): String = buildString(size * 2) {
        for (byte in this@hex) {
            val n = byte.toInt() and 255
            append(digits[n ushr 4]); append(digits[n and 15])
        }
    }
    fun bytes(vararg n: Int) = ByteArray(n.size) { n[it].toByte() }
    var assembler = HevcRtpAssembler()
    var count = 0
    var emitted = 0
    var resets = 0
    output.bufferedWriter().use { out ->
        fun reset() { assembler = HevcRtpAssembler(); resets++; out.appendLine("reset") }
        fun step(seq: Int, ts: Long, marker: Boolean, payload: ByteArray): HevcAccessUnit? {
            val before = payload.copyOf()
            val unit = assembler.accept(HevcRtpPacket(seq, ts, marker, payload))
            check(payload.contentEquals(before))
            val expected = if (unit == null) "-" else {
                emitted++
                check(unit.nals.size in 1..256 && unit.nals.sumOf { it.size + 4 } <= HevcRtpAssembler.LIMIT)
                "${unit.timestamp},${if (unit.discontinuity) 1 else 0},${unit.nals.joinToString(",") { it.hex() }}"
            }
            out.appendLine("$seq\t$ts\t${if (marker) 1 else 0}\t${payload.hex()}\t$expected")
            count++
            return unit
        }
        reset()
        check(step(65535, 1, true, bytes(38,1,7)) != null)
        check(step(0, 2, false, bytes(98,1,147,8)) == null)
        check(step(1, 2, true, bytes(98,1,83,9))!!.nals.single().contentEquals(bytes(38,1,8,9)))
        check(step(2, 3, true, bytes(96,1,0,3,64,1,3,0,3,66,1,4))!!.nals.size == 2)
        check(step(3, 4, false, bytes(98,1,147,1)) == null)
        check(step(5, 4, true, bytes(98,1,83,2)) == null)
        check(step(6, 5, true, bytes(38,1,3))!!.discontinuity)
        check(step(7, 5, true, bytes(38,1,3)) == null)
        check(step(8, 6, true, bytes(96,1,0,7,64,1)) == null)
        check(step(9, 7, true, bytes(38,1,3))!!.discontinuity)
        check(step(-1, 8, true, bytes(38,1,3)) == null)
        check(step(10, -1, true, bytes(38,1,3)) == null)
        check(step(10, 0x100000000L, true, bytes(38,1,3)) == null)
        check(step(10, 0xffffffffL, true, bytes(38,1,3))!!.discontinuity)
        check(step(11, 0, true, bytes(38,1,3)) != null)
        reset()
        repeat(256) { i ->
            val unit = step(i, 1, i == 255, bytes(38,1,i))
            if (i == 255) check(unit!!.nals.size == 256) else check(unit == null)
        }
        reset()
        repeat(257) { i -> check(step(i, 1, i == 256, bytes(38,1,i)) == null) }
        check(step(257, 2, true, bytes(38,1,1))!!.discontinuity)
        // Exact 2 MiB limit, counting the four-byte start code per NAL.
        reset()
        val large = ByteArray(65532).apply { this[0]=38; this[1]=1; this[lastIndex]=7 }
        repeat(32) { i ->
            val unit = step(i, 1, i == 31, large)
            if (i == 31) check(unit!!.nals.sumOf { it.size + 4 } == HevcRtpAssembler.LIMIT) else check(unit == null)
        }
        reset()
        repeat(32) { i -> check(step(i, 1, false, large) == null) }
        check(step(32, 1, true, bytes(38,1,1)) == null)
        check(step(33, 2, true, bytes(38,1,1))!!.discontinuity)
        reset()
        check(step(0, 1, true, ByteArray(65536)) == null)
        check(step(1, 2, false, bytes(98,1,147,1)) == null)
        check(step(2, 3, true, bytes(38,1,2))!!.discontinuity)
        // Random streams mix valid single NALs, aggregation, FU chains and malformed packets.
        repeat(250) {
            reset()
            var seq = random.nextInt(0, 65536)
            var ts = random.nextLong(0, 0x100000000L)
            repeat(12) { i ->
                if (i % 3 == 0) ts = (ts + 1) and 0xffffffffL
                val payload = when (random.nextInt(8)) {
                    0 -> bytes(38,1,random.nextInt(256))
                    1 -> bytes(98,1,147,random.nextInt(256))
                    2 -> bytes(98,1,19,random.nextInt(256))
                    3 -> bytes(98,1,83,random.nextInt(256))
                    4 -> bytes(96,1,0,3,64,1,3,0,3,66,1,4)
                    else -> random.nextBytes(random.nextInt(0, 129))
                }
                step(seq, ts, i % 3 == 2 || random.nextInt(4) == 0, payload)
                seq = (seq + if (random.nextInt(10) == 0) 2 else 1) and 65535
            }
        }
    }
    check(count == 3598 && resets == 256 && emitted > 0)
    check(output.length() <= 32L * 1024 * 1024)
    println("HEVC Kotlin reference: $count packets, $emitted access units, $resets streams")
}
