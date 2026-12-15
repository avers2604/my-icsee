package myicsee.core

import java.net.URI

/** Shared, DNS-free admission policy for diagnostic RTSP signaling and SDP. */
internal object RtspEndpoint {
    fun parse(value: String): URI? {
        if (value.length !in 1..1024 || value.any { it.code !in 33..126 }) return null
        val uri = runCatching { URI(value) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        if (!privateV4(host) || !validAuthority(uri, host)) return null
        return uri.takeIf { validPath(it.rawPath.orEmpty()) }
    }

    private fun privateV4(host: String): Boolean {
        val octets = host.split('.').map { it.toIntOrNull() ?: return false }
        if (octets.size != 4 || octets.any { it !in 0..255 }) return false
        if (octets.joinToString(".") != host) return false
        return when (octets[0]) {
            10 -> true
            172 -> octets[1] in 16..31
            192 -> octets[1] == 168
            else -> false
        }
    }

    private fun validAuthority(uri: URI, host: String): Boolean {
        if (uri.scheme != "rtsp" || uri.rawUserInfo != null) return false
        if (uri.rawFragment != null || uri.rawQuery != null) return false
        if (uri.port != -1 && uri.port !in 1..65535) return false
        val suffix = if (uri.port == -1) "" else ":${uri.port}"
        return uri.rawAuthority == host + suffix
    }

    private fun validPath(path: String): Boolean = path.startsWith('/') &&
        "//" !in path && '%' !in path && path.split('/').none { it == "." || it == ".." }

    private fun port(uri: URI) = if (uri.port == -1) 554 else uri.port
    fun samePeer(first: URI, second: URI) = first.host == second.host && port(first) == port(second)
    fun sameResource(first: URI, second: URI) = samePeer(first, second) && first.rawPath == second.rawPath
}
