package myicsee.app.camera

import myicsee.core.DvripJsonGuard
import org.json.JSONException
import org.json.JSONObject
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException

/** LAN-only XM IPSEARCH. This protocol reports a host, not a verified ONVIF service. */
internal object XmDiscovery {
    const val PORT = 34569
    const val LIMIT = 8192
    private const val HEADER = 20
    private const val COMMAND_OFFSET = 14
    private const val LENGTH_OFFSET = 16
    private const val SEARCH: Short = 1530
    private const val RESPONSE: Short = 1531
    private const val PADDING = 16
    private const val SUCCESS = 100
    private const val XM_TCP_PORT = 34567
    private const val CHANNEL_LIMIT = 64
    private const val HEX_DIGITS = 8
    private const val HEX = 16
    private val packedAddress = Regex("(0[xX])?[a-fA-F0-9]{8}")

    @JvmStatic
    @JvmOverloads
    fun query(versionOne: Boolean = false): ByteArray =
        ByteBuffer
            .allocate(HEADER)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put(0, -1)
            .put(1, if (versionOne) 1 else 0)
            .putShort(COMMAND_OFFSET, SEARCH)
            .array()

    private fun payload(
        data: ByteArray,
        length: Int,
    ): ByteBuffer? {
        val frame = ByteBuffer.wrap(data, 0, length).order(ByteOrder.LITTLE_ENDIAN)
        val sizeField = frame.getInt(LENGTH_OFFSET)
        val validHeader =
            frame[0].toInt() == -1 && frame[1].toInt() in 0..1 && frame.getShort(COMMAND_OFFSET) == RESPONSE
        val validSize = sizeField in 1..(length - HEADER) && length - HEADER - sizeField <= PADDING
        if (!validHeader || !validSize || (HEADER + sizeField until length).any { data[it].toInt() != 0 }) return null
        var size = sizeField
        while (size > 0 && data[HEADER + size - 1].toInt() == 0) size--
        return ByteBuffer.wrap(data, HEADER, size)
    }

    private fun commonInfo(bytes: ByteBuffer): JSONObject? =
        try {
            val json =
                Charsets.UTF_8
                    .newDecoder()
                    .decode(bytes)
                    .toString()
            val reply = if (DvripJsonGuard.valid(json)) JSONObject(json) else null
            if (reply == null || (reply.has("Ret") && reply.opt("Ret") != SUCCESS)) {
                null
            } else {
                reply.optJSONObject("NetWork.NetCommon") ?: reply.optJSONObject("NetCommon")
            }
        } catch (_: CharacterCodingException) {
            null
        } catch (_: JSONException) {
            null
        }

    private fun reportedIp(value: String): String {
        if (!packedAddress.matches(value)) return value
        val raw =
            ByteBuffer
                .allocate(ConnectLan.V4_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(value.takeLast(HEX_DIGITS).toLong(HEX).toInt())
                .array()
        return InetAddress.getByAddress(raw).hostAddress.orEmpty()
    }

    private fun corroborated(net: JSONObject): Boolean {
        val channels = net.opt("ChannelNum") as? Int ?: 0
        return net.opt("TCPPort") == XM_TCP_PORT || (channels in 1..CHANNEL_LIMIT && net.opt("MonMode") == "TCP")
    }

    @JvmStatic
    @JvmOverloads
    fun matches(
        data: ByteArray?,
        length: Int,
        sender: InetAddress?,
        hints: MutableSet<String>? = null,
    ): Boolean {
        if (data == null || length !in (HEADER + 1)..LIMIT || length > data.size) return false
        if (sender == null || !ConnectLan.privateV4(sender)) return false
        val source = sender.hostAddress ?: return false
        val net = payload(data, length)?.let(::commonInfo) ?: return false
        val ip = reportedIp(net.opt("HostIP") as? String ?: return false)
        if (ip == source) return true
        // A dual-interface camera may advertise a stale wired address. Only show the source
        // to the user for confirmation. Never contact an address supplied by the payload.
        val plausible = ip == "0.0.0.0" || ConnectLan.parsePrivateV4(ip) != null
        if (plausible && corroborated(net)) hints?.add(source)
        return false
    }
}
