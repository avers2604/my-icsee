package myicsee.app.camera

import java.net.InetAddress
import java.nio.ByteBuffer

internal object ConnectLan {
    const val V4_BYTES = 4
    private const val MIN_PREFIX = 8
    private const val MAX_PREFIX = 30
    val prefixes = MIN_PREFIX..MAX_PREFIX
    private const val OCTET = 255
    private val canonical = Regex("""(0|[1-9][0-9]{0,2})(\.(0|[1-9][0-9]{0,2})){3}""")

    /** Parse numeric RFC 1918 addresses only, with no DNS lookup. */
    @JvmStatic
    fun parsePrivateV4(value: String?): InetAddress? {
        if (value == null || !canonical.matches(value)) return null
        val parts = value.split('.').map(String::toInt)
        if (parts.any { it > OCTET }) return null
        return InetAddress.getByAddress(ByteArray(V4_BYTES) { parts[it].toByte() }).takeIf(::privateV4)
    }

    @Suppress("MagicNumber") // RFC 1918 network octets
    @JvmStatic
    fun privateV4(address: InetAddress?): Boolean {
        val bytes = address?.address ?: return false
        if (bytes.size != V4_BYTES) return false
        val second = bytes[1].toInt() and OCTET
        return when (bytes[0].toInt() and OCTET) {
            10 -> true
            172 -> second in 16..31
            192 -> second == 168
            else -> false
        }
    }

    private fun bits(address: InetAddress) = ByteBuffer.wrap(address.address).int

    fun usable(
        address: InetAddress?,
        prefix: Int,
    ): Boolean {
        if (address == null || !privateV4(address) || prefix !in prefixes) return false
        val mask = -1 ushr prefix
        val host = bits(address) and mask
        return host != 0 && host != mask
    }

    @JvmStatic
    fun sameSubnet(
        local: InetAddress?,
        peer: InetAddress?,
        prefix: Int,
    ): Boolean {
        if (local == null || peer == null || local == peer) return false
        if (!usable(local, prefix) || !usable(peer, prefix)) return false
        val networkMask = (-1 ushr prefix).inv()
        return ((bits(local) xor bits(peer)) and networkMask) == 0
    }
}
