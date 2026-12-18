package myicsee.core

import java.net.URI

private const val ADDRESS_PARTS = 4
private const val BYTE_MAX = 255
private const val DEFAULT_PORT = 554
private const val FIRST_VISIBLE = 33
private const val LAST_VISIBLE = 126
private const val MAX_URI = 1024
private const val NETWORK_A = 10
private const val NETWORK_B = 172
private const val NETWORK_C = 192
private const val PORT_MAX = 65535
private const val RANGE_END = 31
private const val RANGE_START = 16
private const val SUBNET_C = 168

/** Shared, DNS-free admission policy for diagnostic RTSP signaling and SDP. */
internal object RtspEndpoint {
    fun parse(value: String): URI? {
        if (value.length !in 1..MAX_URI || value.any { it.code !in FIRST_VISIBLE..LAST_VISIBLE }) return null
        val uri = runCatching { URI(value) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        if (!privateV4(host) || !validAuthority(uri, host)) return null
        return uri.takeIf { validPath(it.rawPath.orEmpty()) }
    }

    private fun privateV4(host: String): Boolean {
        val octets = host.split('.').map { it.toIntOrNull() ?: return false }
        if (octets.size != ADDRESS_PARTS || octets.any { it !in 0..BYTE_MAX }) return false
        if (octets.joinToString(".") != host) return false
        return when (octets[0]) {
            NETWORK_A -> true
            NETWORK_B -> octets[1] in RANGE_START..RANGE_END
            NETWORK_C -> octets[1] == SUBNET_C
            else -> false
        }
    }

    private fun validAuthority(
        uri: URI,
        host: String,
    ): Boolean {
        if (uri.scheme != "rtsp" || uri.rawUserInfo != null) return false
        if (uri.rawFragment != null || uri.rawQuery != null) return false
        if (uri.port != -1 && uri.port !in 1..PORT_MAX) return false
        val suffix = if (uri.port == -1) "" else ":${uri.port}"
        return uri.rawAuthority == host + suffix
    }

    private fun validPath(path: String): Boolean =
        path.startsWith('/') &&
            "//" !in path &&
            '%' !in path &&
            path.split('/').none { it == "." || it == ".." }

    private fun port(uri: URI) = if (uri.port == -1) DEFAULT_PORT else uri.port

    fun samePeer(
        first: URI,
        second: URI,
    ) = first.host == second.host && port(first) == port(second)

    fun sameResource(
        first: URI,
        second: URI,
    ) = samePeer(first, second) && first.rawPath == second.rawPath
}
