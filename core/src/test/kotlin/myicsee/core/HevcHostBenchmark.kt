package myicsee.core

private const val FRAME_COUNT = 128
private const val SAMPLES = 21
private const val WARMUP = 8
@Volatile private var retainedUnit: HevcAccessUnit? = null

private data class AssemblyWorkload(val name: String, val packets: List<ByteArray>, val nalSizes: List<Int>, val firstBytes: List<Int>) {
    val bytesPerFrame = nalSizes.sum()
    val checksum = (0 until FRAME_COUNT).sumOf { frame ->
        frame * 3000L + 1 + nalSizes.size + nalSizes.indices.sumOf { nalSizes[it] + firstBytes[it] + 7 }
    }
}

private fun workloads(): List<AssemblyWorkload> {
    fun nal(size: Int, first: Int) = ByteArray(size) { 7 }.apply { this[0] = first.toByte(); this[1] = 1 }
    val ap = byteArrayOf(96, 1, 2, 128.toByte()) + nal(640, 38) + byteArrayOf(2, 128.toByte()) + nal(640, 40)
    val fragments = List(48) { i ->
        ByteArray(1400) { 7 }.apply {
            this[0] = 98; this[1] = 1
            this[2] = (19 or (if (i == 0) 128 else 0) or (if (i == 47) 64 else 0)).toByte()
        }
    }
    return listOf(
        AssemblyWorkload("single", listOf(nal(1400, 38)), listOf(1400), listOf(38)),
        AssemblyWorkload("aggregate", listOf(ap), listOf(640, 640), listOf(38, 40)),
        AssemblyWorkload("fragmented", fragments, listOf(2 + 48 * 1397), listOf(38))
    )
}

private fun assemble(work: AssemblyWorkload): Long {
    val assembler = HevcRtpAssembler()
    var seq = 65520
    var checksum = 0L
    repeat(FRAME_COUNT) { frame ->
        val ts = frame * 3000L + 1
        work.packets.forEachIndexed { index, payload ->
            val last = index == work.packets.lastIndex
            val unit = assembler.accept(HevcRtpPacket(seq, ts, last, payload))
            seq = (seq + 1) and 65535
            if (!last) check(unit == null) else {
                check(unit != null && unit.timestamp == ts && !unit.discontinuity && unit.nals.size == work.nalSizes.size)
                checksum += unit.timestamp + unit.nals.size
                unit.nals.forEachIndexed { i, nal ->
                    check(nal.size == work.nalSizes[i] && (nal.first().toInt() and 255) == work.firstBytes[i] && nal.last() == 7.toByte())
                    checksum += nal.size + (nal.first().toInt() and 255) + (nal.last().toInt() and 255)
                }
                retainedUnit = unit
            }
        }
    }
    return checksum
}

/** Host-only synthetic assembly; no decoder, network, JNI or file IO in timing. */
fun main() {
    for (work in workloads()) {
        repeat(WARMUP) { check(assemble(work) == work.checksum) }
        val times = LongArray(SAMPLES) {
            val start = System.nanoTime()
            val checksum = assemble(work)
            val elapsed = System.nanoTime() - start
            check(checksum == work.checksum && elapsed > 0)
            elapsed
        }
        println(listOf("kotlin", work.name, FRAME_COUNT, FRAME_COUNT * work.packets.size, work.bytesPerFrame, work.checksum, times.joinToString(",")).joinToString("\t"))
    }
    retainedUnit = null
}
