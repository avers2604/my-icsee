package myicsee.core

import java.net.URI

private const val BYTE_MAX = 255
private const val FIRST_VISIBLE = 33
private const val HTTPS_PORT = 443
private const val HTTP_OK = 200
private const val HTTP_PORT = 80
private const val LAST_VISIBLE = 126
private const val MAX_BODY = 65536
private const val MAX_URI = 512
private const val NETWORK_A = 10
private const val NETWORK_B = 172
private const val NETWORK_C = 192
private const val PORT_MAX = 65535
private const val RANGE_END = 31
private const val RANGE_START = 16
private const val SUBNET_C = 168

/** Pure preflight for an experimental injected HTTP transport. Never opens a socket or resolves DNS.
 *  The caller must supply a sender already approved by the existing discovery/subnet guard and
 *  the current bound-network identity; redirects must be disabled before sending any request.
 */
class OnvifTransportPolicy private constructor(
    private val origin: URI,
    private val networkId: Long,
) {
    fun allows(
        endpoint: String,
        currentNetworkId: Long,
    ): Boolean {
        if (networkId != currentNetworkId) return false
        val uri = parse(origin.host, endpoint) ?: return false
        return uri.scheme == origin.scheme && port(uri) == port(origin)
    }

    fun acceptResponse(
        status: Int,
        bytes: Int,
    ): Boolean = status == HTTP_OK && bytes in 1..MAX_BODY

    companion object {
        fun approve(
            sender: String,
            endpoint: String,
            networkId: Long,
        ): OnvifTransportPolicy? = parse(sender, endpoint)?.let { OnvifTransportPolicy(it, networkId) }

        private fun port(uri: URI) =
            if (uri.port != -1) {
                uri.port
            } else if (uri.scheme == "https") {
                HTTPS_PORT
            } else {
                HTTP_PORT
            }

        private fun parse(
            sender: String,
            endpoint: String,
        ): URI? {
            if (endpoint.length !in 1..MAX_URI || !sender.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))) return null
            val parts = sender.split('.').map { it.toInt() }
            val canonical = parts.all { it in 0..BYTE_MAX } && parts.joinToString(".") == sender
            if (!canonical || !privateNetwork(parts[0], parts[1])) return null
            return runCatching { URI(endpoint) }.getOrNull()?.takeIf { validPeer(it, sender) && validPath(it) }
        }

        private fun validPeer(
            uri: URI,
            sender: String,
        ): Boolean {
            if (uri.scheme !in listOf("http", "https") || uri.host != sender) return false
            if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return false
            if (uri.port != -1 && uri.port !in 1..PORT_MAX) return false
            return uri.rawAuthority == sender + if (uri.port == -1) "" else ":" + uri.port
        }

        private fun validPath(uri: URI): Boolean {
            val path = uri.rawPath ?: return false
            if (path.length < 2 || !path.startsWith('/') || "//" in path) return false
            if ('%' in path || uri.normalize().rawPath != path) return false
            return path.none { it.code !in FIRST_VISIBLE..LAST_VISIBLE } &&
                path.split('/').none { it == "." || it == ".." }
        }
    }
}

private fun privateNetwork(
    first: Int,
    second: Int,
): Boolean =
    when (first) {
        NETWORK_A -> true
        NETWORK_B -> second in RANGE_START..RANGE_END
        NETWORK_C -> second == SUBNET_C
        else -> false
    }
