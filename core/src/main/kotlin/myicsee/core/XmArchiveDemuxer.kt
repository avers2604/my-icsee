package myicsee.core

import java.time.LocalDateTime

private const val BITS_PER_BYTE = 8
private const val BYTE_MASK = 255
private const val CODEC_MASK = 15
private const val DATE_MASK = 31
private const val DATE_OFFSET = 8
private const val DAY_SHIFT = 17
private const val FLAGS_OFFSET = 4
private const val FPS_MASK = 31
private const val G711_CODEC = 14
private const val HEIGHT_HIGH = 0xc0
private const val HEIGHT_OFFSET = 7
private const val HEVC_ID = 3
private const val HOUR_SHIFT = 12
private const val LENGTH_OFFSET = 12
private const val MACROBLOCK_EDGE = 8
private const val MARKER_OFFSET = 3
private const val MAX_EDGE = 8192
private const val MINUTE_SHIFT = 6
private const val MONTH_MASK = 15
private const val MONTH_SHIFT = 22
private const val RATE_OFFSET = 5
private const val TIME_MASK = 63
private const val TRIM_RATIO = 4
private const val WIDTH_HIGH = 0x30
private const val WIDTH_OFFSET = 6
private const val WIDTH_SHIFT = 4
private const val YEAR_BASE = 2000
private const val YEAR_SHIFT = 26

sealed interface XmArchiveUnit {
    data class Video(
        val bytes: ByteArray,
        val codec: String,
        val fps: Int,
        val width: Int,
        val height: Int,
        val cameraTime: LocalDateTime?,
    ) : XmArchiveUnit

    data class Alaw(
        val bytes: ByteArray,
    ) : XmArchiveUnit

    data class Metadata(
        val type: Int,
        val bytes: ByteArray,
    ) : XmArchiveUnit

    data object UnsupportedAudio : XmArchiveUnit
}

/** Adapted from Icsee-android XmMediaDemuxer (MIT). Single-threaded; callbacks may stop, not feed. */
class XmArchiveDemuxer(
    allowLeadingPartial: Boolean = false,
    private val emit: (XmArchiveUnit) -> Unit,
) {
    private var synced = !allowLeadingPartial
    var discardedPrefixBytes = 0L
        private set
    private var pending = ByteArray(0)
    private var pendingSize = 0
    private var codec: String? = null
    private var fps = 0
    private var width = 0
    private var height = 0
    private var stopped = false
    private var feeding = false
    val bufferedBytes get() = pendingSize
    internal val retainedBufferCapacity get() = pending.size

    fun stop() {
        stopped = true
        pending = ByteArray(0)
        pendingSize = 0
    }

    private fun append(bytes: ByteArray) {
        val required = pendingSize + bytes.size
        if (required > pending.size) {
            val capacity = maxOf(required, maxOf(MIN_CAPACITY, pending.size * 2)).coerceAtMost(MAX_PENDING)
            pending = pending.copyOf(capacity)
        }
        bytes.copyInto(pending, pendingSize)
        pendingSize = required
    }

    private fun discard(count: Int) {
        if (count == 0) return
        val remaining = pendingSize - count
        // Keep modest reusable capacity, but release large arrays once mostly consumed.
        if (pending.size > SPARE_CAPACITY && remaining <= SPARE_CAPACITY && remaining <= pending.size / TRIM_RATIO) {
            pending = ByteArray(maxOf(MIN_CAPACITY, remaining)).also { pending.copyInto(it, 0, count, pendingSize) }
        } else if (remaining > 0) {
            pending.copyInto(pending, 0, count, pendingSize)
        }
        pendingSize = remaining
    }

    private inner class Header {
        fun u(index: Int): Int = pending[index].toInt() and BYTE_MASK

        fun le32(index: Int): Long =
            (0..MARKER_OFFSET).fold(0L) { value, n ->
                value or (u(index + n).toLong() shl (BITS_PER_BYTE * n))
            }

        fun markerAt(offset: Int): Boolean = u(offset) == 0 && u(offset + 1) == 0 && u(offset + 2) == 1

        fun codecId(offset: Int): Int = u(offset + FLAGS_OFFSET) and CODEC_MASK

        fun frameRate(offset: Int): Int = u(offset + RATE_OFFSET) and FPS_MASK

        fun frameWidth(offset: Int): Int =
            (u(offset + WIDTH_OFFSET) or ((u(offset + FLAGS_OFFSET) and WIDTH_HIGH) shl WIDTH_SHIFT)) * MACROBLOCK_EDGE

        fun frameHeight(offset: Int): Int =
            (u(offset + HEIGHT_OFFSET) or ((u(offset + FLAGS_OFFSET) and HEIGHT_HIGH) shl 2)) * MACROBLOCK_EDGE

        fun plausibleKey(offset: Int): Boolean {
            if (!markerAt(offset) || u(offset + MARKER_OFFSET) != KEY) return false
            val validCodec = codecId(offset) in 2..HEVC_ID && frameRate(offset) != 0
            val validDimensions = frameWidth(offset) != 0 && frameHeight(offset) != 0
            val validLength = le32(offset + LENGTH_OFFSET) in 1..MAX_UNIT_BYTES.toLong()
            return validCodec && validDimensions && validLength && unpackTime(le32(offset + DATE_OFFSET)) != null
        }

        fun headerSize(marker: Int): Int =
            when (marker) {
                KEY -> KEY_HEADER
                DELTA, AUDIO, METADATA -> SHORT_HEADER
                else -> error("Unknown XM marker")
            }

        fun payloadLength(
            offset: Int,
            marker: Int,
        ): Long =
            when (marker) {
                AUDIO, METADATA -> (u(offset + WIDTH_OFFSET) or (u(offset + HEIGHT_OFFSET) shl BITS_PER_BYTE)).toLong()
                KEY -> le32(offset + LENGTH_OFFSET)
                else -> le32(offset + FLAGS_OFFSET)
            }
    }

    private val header = Header()

    private fun synchronize(): Boolean {
        val start = (0..(pendingSize - KEY_HEADER)).firstOrNull(header::plausibleKey)
        val skip = start ?: (pendingSize - (KEY_HEADER - 1)).coerceAtLeast(0)
        discardedPrefixBytes += skip
        require(discardedPrefixBytes <= MAX_PREFIX) { "XM startup synchronization limit" }
        discard(skip)
        synced = start != null
        return synced
    }

    private fun keyUnit(
        offset: Int,
        payload: ByteArray,
    ): XmArchiveUnit.Video {
        codec =
            when (header.codecId(offset)) {
                2 -> "video/avc"
                HEVC_ID -> "video/hevc"
                else -> error("Unsupported XM codec")
            }
        fps = header.frameRate(offset)
        width = header.frameWidth(offset)
        height = header.frameHeight(offset)
        require(fps in 1..FPS_MASK && width in MACROBLOCK_EDGE..MAX_EDGE && height in MACROBLOCK_EDGE..MAX_EDGE) {
            "Invalid XM video configuration"
        }
        val date = requireNotNull(unpackTime(header.le32(offset + DATE_OFFSET))) { "Invalid XM timestamp" }
        return XmArchiveUnit.Video(payload, checkNotNull(codec), fps, width, height, date)
    }

    private fun unit(
        offset: Int,
        marker: Int,
        payload: ByteArray,
    ): XmArchiveUnit =
        when (marker) {
            KEY -> keyUnit(offset, payload)
            DELTA -> XmArchiveUnit.Video(payload, checkNotNull(codec), fps, width, height, null)
            AUDIO ->
                if (header.u(offset + FLAGS_OFFSET) == G711_CODEC && header.u(offset + RATE_OFFSET) == 2) {
                    XmArchiveUnit.Alaw(payload)
                } else {
                    XmArchiveUnit.UnsupportedAudio
                }
            else -> XmArchiveUnit.Metadata(header.u(offset + FLAGS_OFFSET), payload)
        }

    private fun emitNext(offset: Int): Int? {
        require(header.markerAt(offset)) { "Invalid XM marker" }
        val marker = header.u(offset + MARKER_OFFSET)
        val headerSize = header.headerSize(marker)
        if (pendingSize - offset < headerSize) return null
        val length = header.payloadLength(offset, marker)
        require(length in 1..MAX_UNIT_BYTES.toLong()) { "Invalid XM unit length" }
        val end = offset + headerSize + length.toInt()
        return if (pendingSize < end) {
            null
        } else {
            emit(unit(offset, marker, pending.copyOfRange(offset + headerSize, end)))
            end
        }
    }

    private fun consume() {
        var offset = 0
        while (pendingSize - offset >= SHORT_HEADER) {
            if (header.u(offset) == 0 && header.markerAt(offset + 1)) offset++
            offset = emitNext(offset) ?: break
            if (stopped) return
        }
        discard(offset)
    }

    fun feed(bytes: ByteArray) {
        if (stopped) return
        check(!feeding) { "Reentrant XM feed" }
        require(bytes.size <= MAX_UNIT_BYTES && pendingSize.toLong() + bytes.size <= MAX_PENDING) { "XM buffer limit" }
        feeding = true
        try {
            append(bytes)
            if (synced || synchronize()) consume()
        } finally {
            feeding = false
        }
    }

    fun finish() {
        require(synced && pendingSize == 0) { "Incomplete XM media unit" }
    }

    companion object {
        const val MAX_UNIT_BYTES = 2 * 1024 * 1024
        private const val MAX_PENDING = MAX_UNIT_BYTES + 65536
        private const val MAX_PREFIX = 4L * 1024 * 1024
        private const val MIN_CAPACITY = 4096
        private const val SPARE_CAPACITY = 128 * 1024
        private const val KEY_HEADER = 16
        private const val SHORT_HEADER = 8
        private const val KEY = 0xfc
        private const val DELTA = 0xfd
        private const val AUDIO = 0xfa
        private const val METADATA = 0xf9

        private fun unpackTime(t: Long): LocalDateTime? =
            runCatching {
                LocalDateTime.of(
                    YEAR_BASE + ((t ushr YEAR_SHIFT) and TIME_MASK.toLong()).toInt(),
                    ((t ushr MONTH_SHIFT) and MONTH_MASK.toLong()).toInt(),
                    ((t ushr DAY_SHIFT) and DATE_MASK.toLong()).toInt(),
                    ((t ushr HOUR_SHIFT) and DATE_MASK.toLong()).toInt(),
                    ((t ushr MINUTE_SHIFT) and TIME_MASK.toLong()).toInt(),
                    (t and TIME_MASK.toLong()).toInt(),
                )
            }.getOrNull()
    }
}
