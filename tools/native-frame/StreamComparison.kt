package myicsee.core

import java.nio.ByteBuffer
import java.util.Locale

/** Host only. All three paths start with identical RTP datagrams and return owned timestamp + Annex B bytes. */
private data class Sample(
    val packets: List<ByteArray>,
    val expected: ByteArray,
)

private const val WARMUP = 16
private const val ROUNDS = 24
private const val SSRC = 7L
private const val PT = 96

private class Stream {
    private var sequence = 65520
    private var timestamp = -3000

    fun frame(kind: String): Sample {
        val nals = mutableListOf<ByteArray>()

        fun nal(
            size: Int,
            type: Int,
        ): ByteArray =
            ByteArray(size) { (it * 31 + timestamp + sequence).toByte() }.apply {
                this[0] = (type shl 1).toByte()
                this[1] = 1
                nals.add(this)
            }

        fun aggregate(): ByteArray {
            val a = nal(640, 32)
            val b = nal(640, 33)
            return ByteBuffer
                .allocate(1286)
                .put(96)
                .put(1)
                .putShort(640)
                .put(a)
                .putShort(640)
                .put(b)
                .array()
        }

        fun fragments(count: Int): List<ByteArray> {
            val data = nal(count * 1397 + 2, 19)
            return List(count) { i ->
                val flags =
                    when (i) {
                        0 -> 128
                        count - 1 -> 64
                        else -> 0
                    }
                ByteBuffer
                    .allocate(1400)
                    .put(98)
                    .put(1)
                    .put((19 or flags).toByte())
                    .put(data, 2 + i * 1397, 1397)
                    .array()
            }
        }

        val payloads =
            when (kind) {
                "single" -> listOf(nal(1400, 19))
                "aggregate" -> listOf(aggregate())
                "fragmented" -> fragments(48)
                "mixed" -> listOf(aggregate(), nal(256, 34)) + fragments(6)
                "max-packets" -> fragments(64)
                "too-many-packets" -> fragments(65)
                "max-bytes" -> List(16) { nal(65520, 19) }
                else -> error("unknown fixture")
            }
        val packets =
            payloads.mapIndexed { i, payload ->
                val marker = if (i == payloads.lastIndex) 128 else 0
                ByteBuffer
                    .allocate(12 + payload.size)
                    .put(128.toByte())
                    .put((PT or marker).toByte())
                    .putShort(sequence++.toShort())
                    .putInt(timestamp)
                    .putInt(SSRC.toInt())
                    .put(payload)
                    .array()
            }
        val expected = ByteBuffer.allocate(4 + nals.sumOf { it.size + 4 }).putInt(timestamp)
        nals.forEach { expected.putInt(1).put(it) }
        timestamp += 3000
        return Sample(packets, expected.array())
    }
}

private fun pack(packets: List<ByteArray>): ByteArray {
    val result = ByteBuffer.allocate(packets.sumOf { 4 + it.size })
    for (packet in packets) result.putInt(packet.size).put(packet)
    return result.array()
}

// Like HevcRtspPump, reuse an assembler across consecutive timestamps. No intermediate packet envelope.
private fun direct(
    assembler: HevcRtpAssembler,
    packets: List<ByteArray>,
): ByteArray {
    var unit: HevcAccessUnit? = null
    for (raw in packets) {
        check(unit == null)
        val packet = checkNotNull(HevcRtpPacket.parse(raw, PT, SSRC))
        unit = assembler.accept(packet)
    }
    val complete = checkNotNull(unit)
    check(!complete.discontinuity)
    val result = ByteBuffer.allocate(4 + complete.nals.sumOf { 4 + it.size }).putInt(complete.timestamp.toInt())
    complete.nals.forEach { result.putInt(1).put(it) }
    return result.array()
}

private enum class Mode { DIRECT, PACKED, JNI }

private fun runFrame(
    mode: Mode,
    assembler: HevcRtpAssembler,
    sample: Sample,
): ByteArray {
    val packets = sample.packets
    return when (mode) {
        Mode.DIRECT -> direct(assembler, packets)
        Mode.PACKED -> checkNotNull(assembleFrame(pack(packets), packets.size))
        Mode.JNI -> checkNotNull(HevcFrameNative.assemble(pack(packets), packets.size))
    }
}

private fun verify(samples: List<Sample>) {
    for (mode in Mode.entries) {
        val assembler = HevcRtpAssembler()
        var last: Pair<ByteArray, ByteArray>? = null
        for (sample in samples) {
            val output = runFrame(mode, assembler, sample)
            check(output.contentEquals(sample.expected))
            last?.let { check(it.first.contentEquals(it.second)) }
            last = output to sample.expected
        }
    }
}

private fun boundaries() {
    val stream = Stream()
    val maxPackets = stream.frame("max-packets")
    val maxBytes = stream.frame("max-bytes")
    verify(listOf(maxPackets, maxBytes))

    fun reject(
        packed: ByteArray,
        count: Int,
    ) {
        check(assembleFrame(packed, count) == null)
        check(HevcFrameNative.assemble(packed, count) == null)
    }

    val packed = pack(maxBytes.packets)
    check(packed.size == 1024 * 1024)
    val overLimit = packed + byteArrayOf(0)
    ByteBuffer.wrap(overLimit).putInt(15 * 65536, 65533)
    reject(overLimit, 16)
    reject(pack(stream.frame("too-many-packets").packets), 65)
    // Flip the high bit of each byte in turn, covering payload, headers and lengths.
    val mixed = stream.frame("mixed")
    val bytes = pack(mixed.packets)
    var rejected = 0
    var accepted = 0
    for (i in bytes.indices) {
        val edited = bytes.copyOf()
        edited[i] = (edited[i].toInt() xor 0x80).toByte()
        val before = edited.copyOf()
        val expected = assembleFrame(edited, mixed.packets.size)
        val actual = HevcFrameNative.assemble(edited, mixed.packets.size)
        check(edited.contentEquals(before))
        if (expected == null) {
            check(actual == null)
            rejected++
        } else {
            check(actual != null && actual.contentEquals(expected))
            accepted++
        }
    }
    check(accepted > 0 && rejected > 0 && accepted + rejected == bytes.size)
    println("Differential cases: $accepted exact outputs, $rejected matching rejections")
}

@Volatile private var sink: ByteArray? = null

private fun digest(bytes: ByteArray): Long =
    bytes.size.toLong() + bytes[0] + bytes[3] + bytes[bytes.size / 2] + bytes.last()

private fun batch(
    mode: Mode,
    samples: List<Sample>,
): Long {
    val assembler = HevcRtpAssembler()
    var total = 0L
    for (sample in samples) {
        val output = runFrame(mode, assembler, sample)
        sink = output
        total += digest(output)
    }
    return total
}

private fun compare(
    kind: String,
    sampleCount: Int,
    verifyOnly: Boolean,
) {
    val stream = Stream()
    val samples = List(sampleCount) { stream.frame(kind) }
    verify(samples)
    if (verifyOnly) {
        println("Exact sequential frames: $kind $sampleCount")
        return
    }
    val expected = samples.sumOf { digest(it.expected) }
    val timings = Mode.entries.associateWith { LongArray(ROUNDS) }
    for (round in -WARMUP until ROUNDS) {
        for (offset in Mode.entries.indices) {
            val mode = Mode.entries[Math.floorMod(round + offset, Mode.entries.size)]
            val start = System.nanoTime()
            val actual = batch(mode, samples)
            val elapsed = System.nanoTime() - start
            check(actual == expected && elapsed > 0)
            if (round >= 0) timings.getValue(mode)[round] = elapsed
        }
    }
    for ((mode, elapsed) in timings) {
        val sorted = elapsed.sorted()
        val median = (sorted[ROUNDS / 2 - 1] + sorted[ROUNDS / 2]) / (2.0 * sampleCount)
        val p95 = sorted[(ROUNDS * 95 - 1) / 100].toDouble() / sampleCount
        val row = listOf(kind, mode, sampleCount, median, p95, elapsed.joinToString(","))
        println(row.joinToString("\t") { if (it is Double) "%.1f".format(Locale.ROOT, it) else it.toString() })
    }
}

fun main(args: Array<String>) {
    require(args.size == 1 || (args.size == 2 && args[1] == "--verify-only"))
    System.load(java.io.File(args.first()).absolutePath)
    val verifyOnly = args.size == 2
    if (verifyOnly) {
        boundaries()
    } else {
        println("workload\tmode\tframes\tmedian_ns_per_frame\tp95_batch_avg_ns_per_frame\tbatch_ns")
    }
    compare("single", 1024, verifyOnly)
    compare("aggregate", 1024, verifyOnly)
    compare("fragmented", 128, verifyOnly)
    compare("mixed", 256, verifyOnly)
    sink = null
}
