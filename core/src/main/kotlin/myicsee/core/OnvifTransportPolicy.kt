package myicsee.core

import java.net.URI

/** Pure preflight for an experimental injected HTTP transport. Never opens a socket or resolves DNS.
 *  The caller must supply a sender already approved by the existing discovery/subnet guard and
 *  the current bound-network identity; redirects must be disabled before sending any request.
 */
class OnvifTransportPolicy private constructor(private val origin: URI, private val networkId: Long) {
    fun allows(endpoint: String, currentNetworkId: Long): Boolean {
        if (networkId != currentNetworkId) return false
        val uri = parse(origin.host, endpoint) ?: return false
        return uri.scheme == origin.scheme && port(uri) == port(origin)
    }
    fun acceptResponse(status: Int, bytes: Int): Boolean = status == 200 && bytes in 1..65536

    companion object {
        fun approve(sender: String, endpoint: String, networkId: Long): OnvifTransportPolicy? =
            parse(sender, endpoint)?.let { OnvifTransportPolicy(it, networkId) }
        private fun port(uri: URI) = if (uri.port != -1) uri.port else if (uri.scheme == "https") 443 else 80
        private fun parse(sender: String, endpoint: String): URI? {
            if (endpoint.length !in 1..512 || !sender.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))) return null
            val parts = sender.split('.').map { it.toInt() }
            if (parts.any { it !in 0..255 } || parts.joinToString(".") != sender) return null
            if (!(parts[0] == 10 || parts[0] == 172 && parts[1] in 16..31 || parts[0] == 192 && parts[1] == 168)) return null
            val uri = try { URI(endpoint) } catch (_: Exception) { return null }
            if (uri.scheme !in listOf("http", "https") || uri.host != sender || uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
            if (uri.port != -1 && uri.port !in 1..65535) return null
            if (uri.rawAuthority != sender + if (uri.port == -1) "" else ":" + uri.port) return null
            val path = uri.rawPath ?: return null
            if (path.length < 2 || !path.startsWith('/') || "//" in path || '%' in path || uri.normalize().rawPath != path ||
                path.any { it.code !in 33..126 } || path.split('/').any { it == "." || it == ".." }) return null
            return uri
        }
    }
}
