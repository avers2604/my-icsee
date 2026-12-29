package myicsee.app.camera

import java.net.URI

// An identifier is data only. Never open a URL or accept credentials embedded in a QR.
internal object XmSerial {
    private const val MAX_QR = 512
    private val raw = Regex("[0-9a-fA-F]{16}")
    private val field = Regex("""(?i)(sn|serial|serialnumber|devid|deviceid|uuid)""")
    private val json = Regex("""\{\s*"(\w+)"\s*:\s*"([a-fA-F0-9]{16})"\s*}""")

    fun normalize(input: String): String? =
        input.trim().takeIf { raw.matches(it) && it.any { digit -> digit != '0' } }?.lowercase()

    fun fromQr(input: String): String? {
        if (input.length > MAX_QR) return null
        val text = input.trim()
        val entry = json.matchEntire(text)?.groupValues
        val candidate =
            when {
                entry != null && field.matches(entry[1]) -> entry[2]
                text.startsWith("https://") || text.startsWith("icsee://") -> query(text)
                else -> text
            }
        return candidate?.let(::normalize)
    }

    private fun query(text: String): String? {
        val uri = runCatching { URI(text) }.getOrNull() ?: return null
        if (uri.host == null || uri.userInfo != null || uri.fragment != null) return null
        val pair = uri.rawQuery?.split('=', limit = 2) ?: return null
        return pair.getOrNull(1)?.takeIf { field.matches(pair.first()) }
    }
}

internal class CloudLink private constructor(
    val serial: String,
    val channel: Int,
    val auto: Boolean,
) {
    fun encode(): ByteArray = "1|$serial|$channel|$auto".toByteArray(Charsets.US_ASCII)

    companion object {
        const val CHANNELS = 64
        private const val FIELD_COUNT = 4

        fun create(
            serial: String,
            channel: Int,
            auto: Boolean,
        ): CloudLink? {
            val sn = XmSerial.normalize(serial) ?: return null
            return if (channel in 0 until CHANNELS) CloudLink(sn, channel, auto) else null
        }

        fun decode(bytes: ByteArray): CloudLink? {
            val fields = bytes.toString(Charsets.US_ASCII).split('|')
            if (fields.size != FIELD_COUNT || fields.first() != "1") return null
            val (sn, channel, flag) = fields.drop(1)
            val index = channel.toIntOrNull()
            val consent = flag.toBooleanStrictOrNull()
            return if (index == null || consent == null) null else create(sn, index, consent)
        }
    }
}
