package myicsee.core

import java.net.URI
import java.util.Locale

private const val ASCII_SPACE = 32
private const val AUDIO_CLOCK = 8000
private const val DYNAMIC_PT = 96
private const val FIRST_VISIBLE = 33
private const val FORWARD_LIMIT = 900000L
private const val LAST_PT = 127
private const val LAST_VISIBLE = 126
private const val LINE_LIMIT = 2048
private const val MAX_LINES = 256
private const val MAX_SDP_BYTES = 65536
private const val MEDIA_FIELDS = 4
private const val PAYLOAD_INDEX = 3
private const val PCMA_PT = 8
private const val PORT_MAX = 65535
private const val PPS_TYPE = 34
private const val REORDER_LIMIT = 180000L
private const val SERIAL_MIDPOINT = 0x80000000L
private const val SPS_TYPE = 33
private const val TICKS_PER_S = 90000L
private const val UINT32_MASK = 0xffffffffL
private const val US_PER_S = 1000000L
private const val VIDEO_CLOCK = 90000
private const val VPS_TYPE = 32

class RtspTrack(
    val payload: Int,
    val codec: String,
    val clock: Int,
    val control: String,
)

class HevcTracks(
    val video: RtspTrack,
    val audio: RtspTrack?,
    val parameterSets: List<ByteArray> = emptyList(),
)

/** Strict subset: one H265/90000 video, optional mono PCMA/PCMU, no DONL or foreign authority. */
object HevcSdp {
    private fun control(
        origin: URI,
        base: URI,
        s: String,
    ): String? {
        if (s.isEmpty() || s.startsWith("//")) return null
        if (
            s.any { it.code !in FIRST_VISIBLE..LAST_VISIBLE } ||
            s.split('/').any { it == ".." || it == "." }
        ) {
            return null
        }
        val relative = runCatching { URI(s) }.getOrNull() ?: return null
        val result = RtspEndpoint.parse(base.resolve(relative).toString()) ?: return null
        return result.toString().takeIf { RtspEndpoint.samePeer(origin, result) }
    }

    private fun allowed(value: Byte) =
        value.toInt() in ASCII_SPACE..LAST_VISIBLE ||
            value == '\n'.code.toByte() ||
            value == '\r'.code.toByte()

    private fun sections(bytes: ByteArray): List<List<String>>? {
        if (bytes.size !in 1..MAX_SDP_BYTES || !bytes.all(::allowed)) return null
        val rows = bytes.toString(Charsets.US_ASCII).split('\n').map { it.removeSuffix("\r") }
        return group(rows)
    }

    private fun group(rows: List<String>): List<List<String>>? {
        if (rows.size > MAX_LINES || rows.firstOrNull() != "v=0") return null
        if (rows.any { it.length > LINE_LIMIT || '\r' in it }) return null
        val media = mutableListOf<MutableList<String>>()
        for (row in rows) {
            if (row.startsWith("m=")) {
                if (media.size >=
                    MEDIA_FIELDS
                ) {
                    return null
                }
                media.add(mutableListOf(row))
            } else if (media.isNotEmpty()) {
                media.last().add(row)
            }
        }
        return media
    }

    private class TrackInfo(
        val kind: String,
        val pt: Int,
        val mapping: String?,
        val url: String,
    )

    private fun info(
        section: List<String>,
        root: URI,
        base: URI,
    ): TrackInfo? {
        val fields = header(section.first()) ?: return null
        val pt = fields[PAYLOAD_INDEX].toIntOrNull()?.takeIf { it in 0..LAST_PT } ?: return null
        val ctrl = section.filter { it.startsWith("a=control:") }.singleOrNull()?.substringAfter(':') ?: return null
        val url = control(root, base, ctrl) ?: return null
        val maps = section.filter { it.startsWith("a=rtpmap:") }
        val mapping = maps.singleOrNull()?.takeIf { it.startsWith("a=rtpmap:$pt ") }?.substringAfter(' ')
        return if (maps.isNotEmpty() && mapping == null) null else TrackInfo(fields[0], pt, mapping, url)
    }

    private fun header(line: String): List<String>? {
        val fields = line.removePrefix("m=").split(' ')
        if (fields.size != MEDIA_FIELDS ||
            fields[2] != "RTP/AVP" ||
            fields[1].toIntOrNull() !in 0..PORT_MAX
        ) {
            return null
        }
        return fields
    }

    private object Codecs {
        private fun parameter(
            key: String,
            value: String,
            sets: MutableMap<Int, ByteArray>,
        ): Boolean {
            return when (key) {
                "sprop-max-don-diff" -> value == "0"
                "tx-mode" -> value == "SRST"
                "sprop-vps", "sprop-sps", "sprop-pps" -> {
                    val type =
                        when (key) {
                            "sprop-vps" -> VPS_TYPE
                            "sprop-sps" -> SPS_TYPE
                            else -> PPS_TYPE
                        }
                    sets[type] = HevcConfig.sprop(value, type) ?: return false
                    true
                }
                else -> false
            }
        }

        fun parameters(
            section: List<String>,
            pt: Int,
        ): Map<Int, ByteArray>? {
            val fmt = section.filter { it.startsWith("a=fmtp:") }
            if (fmt.isEmpty()) return emptyMap()
            return parseParameters(fmt, pt)
        }

        private fun parseParameters(
            fmt: List<String>,
            pt: Int,
        ): Map<Int, ByteArray>? {
            val prefix = "a=fmtp:$pt "
            val raw = fmt.singleOrNull()?.takeIf { it.startsWith(prefix) } ?: return null
            val sets = linkedMapOf<Int, ByteArray>()
            val seen = hashSetOf<String>()
            return sets.takeIf {
                raw.removePrefix(prefix).split(';').all { param ->
                    val pair = param.trim().split('=', limit = 2)
                    val key = pair[0].lowercase(Locale.ROOT)
                    pair.size == 2 && seen.add(key) && parameter(key, pair[1], sets)
                }
            }
        }

        fun audioCodec(
            pt: Int,
            mapping: String?,
        ): String? {
            val codec =
                when (
                    mapping?.uppercase(Locale.ROOT) ?: when (pt) {
                        0 -> "PCMU/8000"
                        PCMA_PT -> "PCMA/8000"
                        else -> ""
                    }
                ) {
                    "PCMA/8000", "PCMA/8000/1" -> "PCMA"
                    "PCMU/8000", "PCMU/8000/1" -> "PCMU"
                    else -> return null
                }
            val standard = pt == 0 && codec == "PCMU" || pt == PCMA_PT && codec == "PCMA"
            return codec.takeIf { pt >= DYNAMIC_PT || standard }
        }
    }

    private fun resolve(
        video: RtspTrack?,
        audio: RtspTrack?,
        sets: Map<Int, ByteArray>,
    ): HevcTracks? {
        val v = video ?: return null
        if (audio?.let { RtspEndpoint.sameResource(URI(it.control), URI(v.control)) } == true) return null
        val config = if (sets.isEmpty()) emptyList() else (VPS_TYPE..PPS_TYPE).map { sets[it] ?: return null }
        if (config.isNotEmpty() && HevcConfig.fromNals(config) == null) return null
        return HevcTracks(v, audio, config)
    }

    fun parse(
        origin: String,
        contentBase: String?,
        bytes: ByteArray,
    ): HevcTracks? {
        val root = RtspEndpoint.parse(origin) ?: return null
        val base = RtspEndpoint.parse(contentBase ?: origin) ?: return null
        if (!RtspEndpoint.samePeer(root, base)) return null
        val media = sections(bytes) ?: return null
        val tracks = Tracks()
        return tracks
            .takeIf {
                media.all { section ->
                    val details = info(section, root, base)
                    details != null && tracks.add(details, section)
                }
            }?.let { resolve(it.video, it.audio, it.sets) }
    }

    private class Tracks {
        var video: RtspTrack? = null
        var audio: RtspTrack? = null
        var sets: Map<Int, ByteArray> = emptyMap()

        fun add(
            info: TrackInfo,
            section: List<String>,
        ): Boolean =
            when (info.kind) {
                "video" -> addVideo(info, section)
                "audio" -> addAudio(info, section)
                else -> false
            }

        private fun addVideo(
            info: TrackInfo,
            section: List<String>,
        ): Boolean {
            val pt = info.pt
            if (video != null ||
                pt !in DYNAMIC_PT..LAST_PT ||
                !info.mapping.equals("H265/90000", true)
            ) {
                return false
            }
            val params = Codecs.parameters(section, pt)
            if (params != null) {
                sets = params
                video = RtspTrack(pt, "H265", VIDEO_CLOCK, info.url)
            }
            return params != null
        }

        private fun addAudio(
            info: TrackInfo,
            section: List<String>,
        ): Boolean {
            if (audio != null || section.any { it.startsWith("a=fmtp:") }) return false
            val pt = info.pt
            val codec = Codecs.audioCodec(pt, info.mapping)
            if (codec != null) audio = RtspTrack(pt, codec, AUDIO_CLOCK, info.url)
            return codec != null
        }
    }
}

/** Per-source 90kHz relative clock; permits modest B-frame reordering, rejects jumps. */
class Rtp90kClock {
    private var anchor: Long? = null
    private var high = 0L

    fun ptsUs(raw: Long): Long? {
        if (raw !in 0..UINT32_MASK) return null
        val previous = anchor
        if (previous == null) {
            anchor = raw
            return 0L
        }
        return relativeTime(raw, previous)
    }

    private fun relativeTime(
        raw: Long,
        previous: Long,
    ): Long? {
        val delta = ((raw - previous + SERIAL_MIDPOINT) and UINT32_MASK) - SERIAL_MIDPOINT
        if (delta !in -REORDER_LIMIT..FORWARD_LIMIT ||
            high + delta < 0 ||
            high > Long.MAX_VALUE / US_PER_S - FORWARD_LIMIT
        ) {
            return null
        }
        val ticks = high + delta
        if (delta > 0) {
            high = ticks
            anchor = raw
        }
        return ticks * US_PER_S / TICKS_PER_S
    }
}
