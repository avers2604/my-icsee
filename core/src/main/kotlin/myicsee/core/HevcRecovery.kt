package myicsee.core

import java.io.ByteArrayOutputStream

private const val FIRST_IDR = 19
private const val FORBIDDEN_OR_LAYER_HIGH = 129
private const val LAST_IDR = 20
private const val LAST_VCL = 31
private const val LAYER_LOW = 248
private const val MAX_NALS = 256
private const val MAX_PARAMETER_SET = 65536
private const val MAX_TYPE = 40
private const val MIN_NAL = 3
private const val PPS_TYPE = 34
private const val PREFIX_BYTES = 4
private const val TEMPORAL_MASK = 7
private const val TYPE_MASK = 63
private const val VPS_TYPE = 32

class HevcDecodeUnit(
    val bytes: ByteArray,
    val configuration: ByteArray,
    val timestamp: Long,
    val key: Boolean,
    val reconfigure: Boolean,
)

/** Conservative IDR-only recovery. Parameter sets are scoped to this stream, never shared. */
class HevcRecoveryGate {
    private val sets = linkedMapOf<Int, ByteArray>()
    private var running = false

    fun reset() {
        sets.clear()
        running = false
    }

    private fun type(n: ByteArray) = (n[0].toInt() ushr 1) and TYPE_MASK

    private fun annex(nals: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        for (n in nals) {
            out.write(byteArrayOf(0, 0, 0, 1))
            out.write(n)
        }
        return out.toByteArray()
    }

    private fun validNal(nal: ByteArray): Boolean {
        if (nal.size < MIN_NAL || type(nal) > MAX_TYPE) return false
        return nal[0].toInt() and FORBIDDEN_OR_LAYER_HIGH == 0 &&
            nal[1].toInt() and LAYER_LOW == 0 &&
            nal[1].toInt() and TEMPORAL_MASK != 0
    }

    private fun validUnit(unit: HevcAccessUnit): Boolean =
        unit.nals.size in 1..MAX_NALS &&
            unit.nals.sumOf { it.size.toLong() + PREFIX_BYTES } <= HevcRtpAssembler.LIMIT &&
            unit.nals.all(::validNal)

    private fun updateSets(unit: HevcAccessUnit): Boolean {
        val incoming = unit.nals.filter { type(it) in VPS_TYPE..PPS_TYPE }
        if (incoming.any { it.size > MAX_PARAMETER_SET } ||
            incoming.groupBy { type(it) }.values.any { v -> v.any { !it.contentEquals(v.first()) } }
        ) {
            return false
        }
        for (n in incoming) {
            val t = type(n)
            if (sets[t]?.contentEquals(n) != true) {
                running = false
                sets[t] = n.copyOf()
            }
        }
        return true
    }

    fun accept(unit: HevcAccessUnit): HevcDecodeUnit? {
        if (unit.discontinuity) reset()
        if (!validUnit(unit) || !updateSets(unit)) {
            reset()
            return null
        }
        return decode(unit)
    }

    private fun decode(unit: HevcAccessUnit): HevcDecodeUnit? {
        val video = unit.nals.filter { type(it) in 0..LAST_VCL }
        if (video.isEmpty() || !(VPS_TYPE..PPS_TYPE).all { sets.containsKey(it) }) return null
        val key = video.all { type(it) in FIRST_IDR..LAST_IDR }
        return if (!running && !key) null else frame(unit, key)
    }

    private fun frame(
        unit: HevcAccessUnit,
        key: Boolean,
    ): HevcDecodeUnit {
        val reconfigure = !running
        running = true
        return HevcDecodeUnit(
            annex(unit.nals),
            annex((VPS_TYPE..PPS_TYPE).map { sets.getValue(it) }),
            unit.timestamp,
            key,
            reconfigure,
        )
    }
}
