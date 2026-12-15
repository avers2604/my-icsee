package myicsee.core

import java.time.LocalDateTime

sealed interface XmArchiveUnit {
    data class Video(
        val bytes: ByteArray,
        val codec: String,
        val fps: Int,
        val width: Int,
        val height: Int,
        val cameraTime: LocalDateTime?,
    ) : XmArchiveUnit

    data class Alaw(val bytes: ByteArray) : XmArchiveUnit
    data class Metadata(val type: Int, val bytes: ByteArray) : XmArchiveUnit
    data object UnsupportedAudio : XmArchiveUnit
}

/** Adapted from Icsee-android XmMediaDemuxer (MIT). Single-threaded; callbacks may stop, not feed. */
class XmArchiveDemuxer(allowLeadingPartial: Boolean = false, private val emit: (XmArchiveUnit) -> Unit) {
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
        if (pending.size > SPARE_CAPACITY && remaining <= SPARE_CAPACITY && remaining <= pending.size / 4) {
            pending = ByteArray(maxOf(MIN_CAPACITY, remaining)).also { pending.copyInto(it, 0, count, pendingSize) }
        } else if (remaining > 0) {
            pending.copyInto(pending, 0, count, pendingSize)
        }
        pendingSize = remaining
    }

    private fun u(index: Int): Int = pending[index].toInt() and 255

    private fun le32(index: Int): Long = (0..3).fold(0L) { value, n ->
        value or (u(index + n).toLong() shl (8 * n))
    }

    private fun markerAt(offset: Int): Boolean = u(offset) == 0 && u(offset + 1) == 0 && u(offset + 2) == 1
    private fun codecId(offset: Int): Int = u(offset + 4) and 15
    private fun frameRate(offset: Int): Int = u(offset + 5) and 31
    private fun frameWidth(offset: Int): Int = (u(offset + 6) or ((u(offset + 4) and 0x30) shl 4)) * 8
    private fun frameHeight(offset: Int): Int = (u(offset + 7) or ((u(offset + 4) and 0xc0) shl 2)) * 8

    private fun plausibleKey(offset: Int): Boolean {
        if (!markerAt(offset) || u(offset + 3) != KEY) return false
        val validCodec = codecId(offset) in 2..3 && frameRate(offset) != 0
        val validDimensions = frameWidth(offset) != 0 && frameHeight(offset) != 0
        val validLength = le32(offset + 12) in 1..MAX_UNIT_BYTES.toLong()
        return validCodec && validDimensions && validLength && unpackTime(le32(offset + 8)) != null
    }

    private fun synchronize(): Boolean {
        val start = (0..(pendingSize - KEY_HEADER)).firstOrNull(::plausibleKey)
        val skip = start ?: (pendingSize - (KEY_HEADER - 1)).coerceAtLeast(0)
        discardedPrefixBytes += skip
        require(discardedPrefixBytes <= MAX_PREFIX) { "XM startup synchronization limit" }
        discard(skip)
        synced = start != null
        return synced
    }

    private fun headerSize(marker: Int): Int = when (marker) {
        KEY -> KEY_HEADER
        DELTA, AUDIO, METADATA -> SHORT_HEADER
        else -> error("Unknown XM marker")
    }

    private fun payloadLength(offset: Int, marker: Int): Long = when (marker) {
        AUDIO, METADATA -> (u(offset + 6) or (u(offset + 7) shl 8)).toLong()
        KEY -> le32(offset + 12)
        else -> le32(offset + 4)
    }

    private fun keyUnit(offset: Int, payload: ByteArray): XmArchiveUnit.Video {
        codec = when (codecId(offset)) {
            2 -> "video/avc"
            3 -> "video/hevc"
            else -> error("Unsupported XM codec")
        }
        fps = frameRate(offset)
        width = frameWidth(offset)
        height = frameHeight(offset)
        require(fps in 1..31 && width in 8..8192 && height in 8..8192) { "Invalid XM video configuration" }
        val date = requireNotNull(unpackTime(le32(offset + 8))) { "Invalid XM timestamp" }
        return XmArchiveUnit.Video(payload, checkNotNull(codec), fps, width, height, date)
    }

    private fun unit(offset: Int, marker: Int, payload: ByteArray): XmArchiveUnit = when (marker) {
        KEY -> keyUnit(offset, payload)
        DELTA -> XmArchiveUnit.Video(payload, checkNotNull(codec), fps, width, height, null)
        AUDIO -> if (u(offset + 4) == 14 && u(offset + 5) == 2) {
            XmArchiveUnit.Alaw(payload)
        } else {
            XmArchiveUnit.UnsupportedAudio
        }
        else -> XmArchiveUnit.Metadata(u(offset + 4), payload)
    }

    private fun consume() {
        var offset = 0
        while (pendingSize - offset >= SHORT_HEADER) {
            if (u(offset) == 0 && markerAt(offset + 1)) offset++
            if (pendingSize - offset < SHORT_HEADER) break
            require(markerAt(offset)) { "Invalid XM marker" }
            val marker = u(offset + 3)
            val header = headerSize(marker)
            if (pendingSize - offset < header) break
            val length = payloadLength(offset, marker)
            require(length in 1..MAX_UNIT_BYTES.toLong()) { "Invalid XM unit length" }
            if (pendingSize - offset < header + length) break
            val end = offset + header + length.toInt()
            emit(unit(offset, marker, pending.copyOfRange(offset + header, end)))
            if (stopped) return
            offset = end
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

        private fun unpackTime(t: Long): LocalDateTime? = runCatching {
            LocalDateTime.of(
                2000 + ((t ushr 26) and 63).toInt(),
                ((t ushr 22) and 15).toInt(),
                ((t ushr 17) and 31).toInt(),
                ((t ushr 12) and 31).toInt(),
                ((t ushr 6) and 63).toInt(),
                (t and 63).toInt(),
            )
        }.getOrNull()
    }
}
