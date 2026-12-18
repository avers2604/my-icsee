package myicsee.core

import java.util.Base64

private const val ANNEX_PREFIX_LENGTH = 4
private const val BASE_DEPTH = 8
private const val BITS_PER_BYTE = 8
private const val BYTE_MASK = 255
private const val EMULATION_PREVENTION = 3
private const val LEVEL_1 = 30
private const val LEVEL_2 = 60
private const val LEVEL_2_1 = 63
private const val LEVEL_3 = 90
private const val LEVEL_3_1 = 93
private const val LEVEL_4 = 120
private const val LEVEL_4_1 = 123
private const val LEVEL_5 = 150
private const val LEVEL_5_1 = 153
private const val LEVEL_5_2 = 156
private const val LEVEL_6 = 180
private const val LEVEL_6_1 = 183
private const val LEVEL_6_2 = 186
private const val MAX_ANNEX_BYTES = 196620
private const val MAX_CHROMA_FORMAT = 3
private const val MAX_DEPTH = 10
private const val MAX_EDGE = 8192
private const val MAX_GOLOMB_PREFIX = 16
private const val MAX_NAL = 65536
private const val MAX_PPS_ID = 63
private const val MAX_READ_BITS = 24
private const val MAX_SPS_ID = 15
private const val MIN_ANNEX_BYTES = 21
private const val MIN_EDGE = 8
private const val MIN_NAL = 3
private const val MSB_INDEX = 7
private const val PARAMETER_SET_COUNT = 3
private const val PPS_TYPE = 34
private const val PREFIX_LAST = 3
private const val PROFILE_BITS = 5
private const val PROFILE_FLAGS_BITS = 80
private const val SUBLAYER_BITS = 3
private const val SUBLAYER_LIMIT = 6
private const val SUBLAYER_PROFILE_BITS = 88
private const val SUBLAYER_SLOTS = 8
private const val S_PROP_MAX = 2048
private const val S_PROP_MIN = 4
private const val VPS_ID_BITS = 4
private const val VPS_TYPE = 32

/** Bounded single-layer Main/Main10 parameter-set metadata, not a complete HEVC validator. */
data class HevcConfig(
    val codedWidth: Int,
    val codedHeight: Int,
    val width: Int,
    val height: Int,
    val profile: Int,
    val bitDepth: Int,
    val level: Int,
) {
    companion object {
        private fun valid(
            n: ByteArray,
            t: Int,
        ) = n.size in MIN_NAL..MAX_NAL && (n[0].toInt() and BYTE_MASK) == t * 2 && (n[1].toInt() and BYTE_MASK) == 1

        fun sprop(
            value: String,
            type: Int,
        ): ByteArray? {
            if (type !in VPS_TYPE..PPS_TYPE ||
                value.length !in S_PROP_MIN..S_PROP_MAX ||
                !value.matches(Regex("[A-Za-z0-9+/]+={0,2}"))
            ) {
                return null
            }
            val n = runCatching { Base64.getDecoder().decode(value) }.getOrNull() ?: return null
            return n.takeIf {
                valid(
                    it,
                    type,
                ) &&
                    Base64.getEncoder().encodeToString(it).trimEnd('=') == value.trimEnd('=')
            }
        }

        private fun bits(n: ByteArray): Bits {
            val out = ByteArray(n.size - 2)
            var count = 0
            var zeros = 0
            for (i in 2 until n.size) {
                val b = n[i].toInt() and BYTE_MASK
                if (zeros == 2) {
                    if (b == EMULATION_PREVENTION) {
                        require(i + 1 < n.size && (n[i + 1].toInt() and BYTE_MASK) <= EMULATION_PREVENTION)
                        zeros = 0
                        continue
                    }
                    require(b > 2)
                }
                out[count++] = n[i]
                zeros = if (b == 0) zeros + 1 else 0
            }
            return Bits(out.copyOf(count))
        }

        private fun skipSublayers(
            s: Bits,
            sub: Int,
        ) {
            val profiles = BooleanArray(sub)
            val levels = BooleanArray(sub)
            for (i in 0 until sub) {
                profiles[i] = s.read(1) != 0
                levels[i] = s.read(1) != 0
            }
            if (sub > 0) for (i in sub until SUBLAYER_SLOTS) require(s.read(2) == 0)
            for (i in 0 until sub) {
                if (profiles[i]) s.skip(SUBLAYER_PROFILE_BITS)
                if (levels[i]) s.skip(BITS_PER_BYTE)
            }
        }

        private fun validLevel(level: Int) =
            level in
                setOf(
                    LEVEL_1,
                    LEVEL_2,
                    LEVEL_2_1,
                    LEVEL_3,
                    LEVEL_3_1,
                    LEVEL_4,
                    LEVEL_4_1,
                    LEVEL_5,
                    LEVEL_5_1,
                    LEVEL_5_2,
                    LEVEL_6,
                    LEVEL_6_1,
                    LEVEL_6_2,
                )

        fun fromNals(nals: List<ByteArray>): HevcConfig? =
            try {
                require(nals.size == PARAMETER_SET_COUNT && nals.indices.all { valid(nals[it], VPS_TYPE + it) })
                val vps = bits(nals[0]).read(VPS_ID_BITS)
                val s = bits(nals[1])
                require(s.read(VPS_ID_BITS) == vps)
                val sub = s.read(SUBLAYER_BITS)
                require(sub <= SUBLAYER_LIMIT)
                s.read(1)
                require(s.read(2) == 0)
                s.read(1)
                val profile = s.read(PROFILE_BITS)
                require(profile in 1..2)
                s.skip(PROFILE_FLAGS_BITS)
                val level = s.read(BITS_PER_BYTE)
                require(validLevel(level))
                skipSublayers(s, sub)
                val id = s.ue(MAX_SPS_ID)
                require(s.ue(MAX_CHROMA_FORMAT) == 1)
                val w = s.ue(MAX_EDGE)
                val h = s.ue(MAX_EDGE)
                require(w >= MIN_EDGE && h >= MIN_EDGE)
                var width = w
                var height = h
                if (s.read(1) != 0) {
                    width -= 2 * (s.ue(MAX_EDGE) + s.ue(MAX_EDGE))
                    height -= 2 * (s.ue(MAX_EDGE) + s.ue(MAX_EDGE))
                }
                require(width >= MIN_EDGE && height >= MIN_EDGE)
                val depth = BASE_DEPTH + s.ue(2)
                require(BASE_DEPTH + s.ue(2) == depth && (depth == BASE_DEPTH || depth == MAX_DEPTH && profile == 2))
                val p = bits(nals[2])
                p.ue(MAX_PPS_ID)
                require(p.ue(MAX_SPS_ID) == id)
                HevcConfig(w, h, width, height, profile, depth, level)
            } catch (_: IllegalArgumentException) {
                null
            }

        private fun prefix(
            data: ByteArray,
            i: Int,
        ) = i + PREFIX_LAST < data.size &&
            data[i] == 0.toByte() &&
            data[i + 1] == 0.toByte() &&
            data[i + 2] == 0.toByte() &&
            data[i + PREFIX_LAST] == 1.toByte()

        fun fromAnnexB(data: ByteArray): HevcConfig? {
            if (data.size !in MIN_ANNEX_BYTES..MAX_ANNEX_BYTES) return null
            if (!prefix(data, 0)) return null
            val nals = mutableListOf<ByteArray>()
            var start = ANNEX_PREFIX_LENGTH
            var i = ANNEX_PREFIX_LENGTH
            while (i < data.size) {
                if (prefix(data, i)) {
                    if (nals.size >=
                        2
                    ) {
                        return null
                    }
                    nals.add(data.copyOfRange(start, i))
                    start = i + ANNEX_PREFIX_LENGTH
                    i = start
                } else {
                    i++
                }
            }
            nals.add(data.copyOfRange(start, data.size))
            return fromNals(nals)
        }
    }

    private class Bits(
        private val bytes: ByteArray,
    ) {
        private var position = 0

        fun read(n: Int): Int {
            require(n in 0..MAX_READ_BITS && position + n <= bytes.size * BITS_PER_BYTE)
            var value = 0
            repeat(n) {
                value =
                    (value shl 1) or
                    ((bytes[position / BITS_PER_BYTE].toInt() ushr (MSB_INDEX - position % BITS_PER_BYTE)) and 1)
                position++
            }
            return value
        }

        fun skip(n: Int) {
            require(n >= 0 && position + n <= bytes.size * BITS_PER_BYTE)
            position += n
        }

        fun ue(max: Int): Int {
            var z = 0
            while (read(1) ==
                0
            ) {
                require(++z <= MAX_GOLOMB_PREFIX)
            }
            val v = (1 shl z) - 1 + read(z)
            require(v <= max)
            return v
        }
    }
}
