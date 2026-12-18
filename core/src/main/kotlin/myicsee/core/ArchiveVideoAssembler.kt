package myicsee.core

private const val AVC_AUD = 9
private const val AVC_FILLER = 12
private const val AVC_IDR = 5
private const val AVC_PPS = 8
private const val AVC_SEI = 6
private const val AVC_SPS = 7
private const val AVC_TYPE_MASK = 31
private const val FIRST_IDR = 19
private const val FIRST_IRAP = 16
private const val FIRST_RASL = 8
private const val FRAME_RATE_LIMIT = 31
private const val HEVC_PPS = 34
private const val HEVC_SPS = 33
private const val HEVC_SUFFIX_SEI = 40
private const val HEVC_TYPE_MASK = 63
private const val HEVC_VPS = 32
private const val LAST_IDR = 20
private const val LAST_IRAP = 21
private const val LAST_RASL = 9
private const val LAST_VCL = 31
private const val LONG_PREFIX = 4
private const val MAX_EDGE = 8192
private const val MAX_NALS = 4096
private const val MAX_SET_BYTES = 65536
private const val MIN_EDGE = 8
private const val NAL_FORBIDDEN_BIT = 128
private const val SHORT_PREFIX = 3
private const val TEMPORAL_ID_MASK = 7

/** Adapted from Icsee-android RecordingVideoAssembler (MIT). One XM wrapper is one picture. */
class ArchiveVideoAssembler {
    private var format: Triple<String, Int, Int>? = null
    private val parameters = linkedMapOf<Int, ByteArray>()
    private var configuration = emptyList<ByteArray>()
    private var started = false
    private var droppingRasl = false

    private class Picture(
        val unit: XmArchiveUnit.Video,
    ) {
        val avc = unit.codec == "video/avc"
        val needed = if (avc) listOf(AVC_SPS, AVC_PPS) else listOf(HEVC_VPS, HEVC_SPS, HEVC_PPS)
        val nals = splitNals(unit.bytes)

        fun type(n: ByteArray): Int {
            if (!avc) require(n.size >= 2 && (n[1].toInt() and TEMPORAL_ID_MASK) != 0) { "Invalid HEVC header" }
            return if (avc) n[0].toInt() and AVC_TYPE_MASK else (n[0].toInt() ushr 1) and HEVC_TYPE_MASK
        }

        val video get() = nals.firstOrNull { if (avc) type(it) in 1..AVC_IDR else type(it) in 0..LAST_VCL }

        fun encoded(): ByteArray {
            val clean = nals.filter { if (avc) type(it) in 1..AVC_FILLER else type(it) in 0..HEVC_SUFFIX_SEI }
            val total = clean.sumOf { it.size.toLong() + LONG_PREFIX }
            require(total <= XmArchiveDemuxer.MAX_UNIT_BYTES) { "Picture limit" }
            val out = java.io.ByteArrayOutputStream(total.toInt())
            clean.forEach {
                out.write(prefix)
                out.write(it)
            }
            return out.toByteArray()
        }
    }

    private fun configure(unit: XmArchiveUnit.Video) {
        require(
            unit.codec in setOf("video/avc", "video/hevc") &&
                unit.width in MIN_EDGE..MAX_EDGE &&
                unit.height in MIN_EDGE..MAX_EDGE &&
                unit.fps in 1..FRAME_RATE_LIMIT,
        )
        val next = Triple(unit.codec, unit.width, unit.height)
        val formatChanged = next != format
        if (formatChanged) {
            format = next
            parameters.clear()
            configuration = emptyList()
            started = false
            droppingRasl = false
        }
    }

    private fun collect(picture: Picture) {
        for (n in picture.nals) {
            val t = picture.type(n)
            if (t in picture.needed) {
                require(n.size <= MAX_SET_BYTES) { "Parameter set limit" }
                if (parameters[t]?.contentEquals(n) == false) {
                    started = false
                    droppingRasl = false
                }
                parameters[t] = n
            }
        }
    }

    fun assemble(unit: XmArchiveUnit.Video): ArchiveVideoSample? {
        configure(unit)
        val picture = Picture(unit)
        collect(picture)
        if (!parameters.keys.containsAll(picture.needed)) return null
        return picture.video?.let { prepare(picture, picture.type(it)) }
    }

    private fun prepare(
        picture: Picture,
        first: Int,
    ): ArchiveVideoSample? {
        val avc = picture.avc
        val key = if (avc) first == AVC_IDR else first in FIRST_IRAP..LAST_IRAP
        val missingKey = !started && !key
        val rasl = !avc && droppingRasl && first in FIRST_RASL..LAST_RASL
        return if (missingKey || rasl) null else sample(picture, first, key)
    }

    private fun sample(
        picture: Picture,
        first: Int,
        key: Boolean,
    ): ArchiveVideoSample {
        val avc = picture.avc
        val unit = picture.unit
        val needed = picture.needed
        if (!avc && key) {
            droppingRasl = first !in FIRST_IDR..LAST_IDR
        } else if (first !in AVC_SEI..AVC_AUD) {
            droppingRasl = false
        }
        val nextConfig = needed.map { parameters.getValue(it) }
        val changed =
            configuration.size != nextConfig.size ||
                configuration
                    .zip(
                        nextConfig,
                    ).any { !it.first.contentEquals(it.second) }
        configuration = nextConfig
        started = true
        return ArchiveVideoSample(
            picture.encoded(),
            unit.codec,
            unit.width,
            unit.height,
            unit.fps,
            unit.cameraTime,
            configuration.map {
                prefix +
                    it
            },
            key,
            changed,
        )
    }

    companion object {
        private val prefix = byteArrayOf(0, 0, 0, 1)

        private fun prefixLength(
            bytes: ByteArray,
            i: Int,
        ): Int =
            when {
                bytes[i] != 0.toByte() || bytes[i + 1] != 0.toByte() -> 0
                i + LONG_PREFIX <= bytes.size &&
                    bytes[i + 2] == 0.toByte() &&
                    bytes[i + SHORT_PREFIX] == 1.toByte() -> LONG_PREFIX
                bytes[i + 2] == 1.toByte() -> SHORT_PREFIX
                else -> 0
            }

        fun splitNals(bytes: ByteArray): List<ByteArray> {
            require(bytes.size in LONG_PREFIX..XmArchiveDemuxer.MAX_UNIT_BYTES)
            val result = mutableListOf<ByteArray>()
            var start = -1
            var i = 0

            fun add(end: Int) {
                require(start >= 0 && end > start && result.size < MAX_NALS) { "Invalid Annex-B NAL" }
                val n = bytes.copyOfRange(start, end)
                require(
                    n[0].toInt() and NAL_FORBIDDEN_BIT == 0,
                )
                result.add(n)
            }
            while (i + SHORT_PREFIX <= bytes.size) {
                val p = prefixLength(bytes, i)
                if (p == 0) {
                    i++
                    continue
                }
                if (start >= 0) add(i) else require(i == 0) { "Unexpected Annex-B prefix" }
                start = i + p
                i = start
            }
            add(bytes.size)
            return result
        }
    }
}

data class ArchiveVideoSample(
    val bytes: ByteArray,
    val codec: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val cameraTime: java.time.LocalDateTime?,
    val configuration: List<ByteArray>,
    val key: Boolean,
    val configurationChanged: Boolean,
)
