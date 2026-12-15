package myicsee.core

import java.nio.ByteBuffer

/** Host-only, complete access unit per call; never a production stream decoder. */
internal object HevcFrameNative {
    @JvmStatic external fun assemble(packed: ByteArray, count: Int): ByteArray?
}

private const val MAX_PACKED = 1024 * 1024
private const val MAX_PACKETS = 64
private const val SAMPLES = 21
private const val FRAMES = 128

internal fun assembleFrame(packed: ByteArray, count: Int): ByteArray? {
    if (count !in 1..MAX_PACKETS || packed.size !in 4..MAX_PACKED) return null
    val input = ByteBuffer.wrap(packed)
    val assembler = HevcRtpAssembler()
    var previous: Int? = null
    var timestamp: Long? = null
    var result: HevcAccessUnit? = null
    repeat(count) { i ->
        if (input.remaining() < 4) return null
        val size = input.int
        if (size !in 14..65535 || size > input.remaining()) return null
        val raw = ByteArray(size).also { input.get(it) }
        val packet = HevcRtpPacket.parse(raw, 96, 7L) ?: return null
        if (previous != null && packet.sequence != ((previous!! + 1) and 65535)) return null
        if (timestamp != null && timestamp != packet.timestamp) return null
        if (packet.marker != (i == count - 1)) return null
        previous = packet.sequence
        timestamp = packet.timestamp
        val unit = assembler.accept(packet)
        if (i == count - 1) result = unit else if (unit != null) return null
    }
    if (input.hasRemaining()) return null
    val unit = result ?: return null
    if (unit.discontinuity || unit.timestamp != timestamp) return null
    val out = ByteBuffer.allocate(4 + unit.nals.sumOf { it.size + 4 })
    out.putInt(unit.timestamp.toInt())
    for (nal in unit.nals) out.putInt(1).put(nal)
    return out.array()
}

private data class Fixture(val name: String, val packets: List<ByteArray>, val expected: ByteArray)

private fun fixtures(): List<Fixture> {
    fun nal(size: Int, first: Int) = ByteArray(size) { 7 }.apply { this[0] = first.toByte(); this[1] = 1 }
    fun fixture(name: String, payloads: List<ByteArray>, nals: List<ByteArray>): Fixture {
        val packets = payloads.mapIndexed { i, payload ->
            ByteBuffer.allocate(12 + payload.size).put(128.toByte())
                .put((96 or if (i == payloads.lastIndex) 128 else 0).toByte())
                .putShort((65520 + i).toShort()).putInt(-1).putInt(7).put(payload).array()
        }
        val expected = ByteBuffer.allocate(4 + nals.sumOf { it.size + 4 }).putInt(-1)
        nals.forEach { expected.putInt(1).put(it) }
        return Fixture(name, packets, expected.array())
    }
    val a = nal(640, 38); val b = nal(640, 40)
    val fragments = List(48) { i -> ByteArray(1400) { 7 }.apply {
        this[0] = 98; this[1] = 1
        this[2] = (19 or (if (i == 0) 128 else 0) or (if (i == 47) 64 else 0)).toByte()
    } }
    return listOf(fixture("single", listOf(nal(1400, 38)), listOf(nal(1400, 38))),
        fixture("aggregate", listOf(byteArrayOf(96,1,2,128.toByte()) + a + byteArrayOf(2,128.toByte()) + b), listOf(a,b)),
        fixture("fragmented", fragments, listOf(nal(67058, 38))))
}

private fun pack(packets: List<ByteArray>): ByteArray {
    val out = ByteBuffer.allocate(packets.sumOf { it.size + 4 })
    packets.forEach { out.putInt(it.size).put(it) }
    return out.array()
}

private fun verify(parse: (ByteArray, Int) -> ByteArray?) {
    val fixtures = fixtures()
    for (fixture in fixtures) {
        val packed = pack(fixture.packets)
        val original = packed.copyOf()
        check(parse(packed, fixture.packets.size)?.contentEquals(fixture.expected) == true)
        check(packed.contentEquals(original))
        check(parse(packed + byteArrayOf(0), fixture.packets.size) == null)
        check(parse(packed.copyOf(packed.size - 1), fixture.packets.size) == null)
        check(parse(packed, 0) == null && parse(packed, 65) == null)
    }
    val packets = fixtures.last().packets
    fun altered(index: Int, byte: Int, value: Byte): ByteArray = pack(packets.mapIndexed { i, p ->
        if (i == index) p.copyOf().apply { this[byte] = value } else p
    })
    check(parse(altered(1, 3, 0), 48) == null) // sequence gap
    check(parse(altered(1, 7, 0), 48) == null) // different timestamp
    check(parse(altered(1, 1, 224.toByte()), 48) == null) // early marker
    check(parse(altered(1, 11, 8), 48) == null) // foreign SSRC
    check(parse(altered(47, 14, 19), 48) == null) // missing FU end
    check(parse(ByteArray(MAX_PACKED + 1), 1) == null)
    check(parse(byteArrayOf(-1,-1,-1,-1), 1) == null)
    check(parse(pack(packets.dropLast(1)), 47) == null)
}

@Volatile private var retained: ByteArray? = null
private fun measure(fixture: Fixture, parse: (ByteArray, Int) -> ByteArray?): Long {
    var checksum = 0L
    repeat(FRAMES) {
        // Both modes include exactly the same packing work and owned output.
        val result = checkNotNull(parse(pack(fixture.packets), fixture.packets.size))
        check(result.size == fixture.expected.size)
        checksum += result.size + (result.first().toInt() and 255) + (result.last().toInt() and 255)
        retained = result
    }
    return checksum
}

fun main(args: Array<String>) {
    require(args.size <= 2 && (args.size < 2 || args[1] == "--verify-only"))
    verify(::assembleFrame)
    println("Kotlin complete-frame probe: exact output and malformed input checks passed")
    if (args.isEmpty()) return
    System.load(java.io.File(args.first()).absolutePath)
    verify(HevcFrameNative::assemble)
    println("JNI complete-frame probe: exact output and malformed input checks passed")
    if (args.size == 2) return
    for (fixture in fixtures()) {
        val modes = listOf("kotlin" to ::assembleFrame, "jni" to HevcFrameNative::assemble)
        val checksum = FRAMES.toLong() * (fixture.expected.size + 255 + 7)
        for ((_, run) in modes) repeat(8) { check(measure(fixture, run) == checksum) }
        val times = modes.associate { it.first to LongArray(SAMPLES) }
        repeat(SAMPLES) { sample ->
            for ((name, run) in if (sample % 2 == 0) modes else modes.reversed()) {
                val start = System.nanoTime()
                val actual = measure(fixture, run)
                val elapsed = System.nanoTime() - start
                check(actual == checksum && elapsed > 0)
                times.getValue(name)[sample] = elapsed
            }
        }
        for ((name, values) in times) {
            println(listOf(name, fixture.name, FRAMES, fixture.packets.size, fixture.expected.size, checksum, values.joinToString(",")).joinToString("\t"))
            val sorted = values.sorted()
            println("$name ${fixture.name}: median ns/frame=${sorted[10].toDouble() / FRAMES}, p95 batch-average ns/frame=${sorted[19].toDouble() / FRAMES}")
        }
    }
    retained = null
}
