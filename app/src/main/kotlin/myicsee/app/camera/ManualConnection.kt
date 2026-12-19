package myicsee.app.camera

import java.net.URI

private const val FIRST_PRINTABLE = 33
private const val LAST_PRINTABLE = 126
private const val MAX_URI = 512

/** Parsing is local. Never resolve a name or probe an address while typing. */
internal object ManualConnection {
    fun x3Stream(ip: String): String? {
        val local = ConnectLan.parsePrivateV4(ip.trim()) ?: return null
        return stream("rtsp://${local.hostAddress}:554/1")
    }

    fun onvif(raw: String): Candidate? {
        val value = raw.trim()
        if (value.isEmpty() || value.length > MAX_URI) return null
        val base = if ("://" in value) value else "http://$value"
        return runCatching { URI(base) }.getOrNull()?.let { candidate(base, it) }
    }

    private fun candidate(
        base: String,
        uri: URI,
    ): Candidate? {
        val host = uri.host ?: return null
        val peer = ConnectLan.parsePrivateV4(host) ?: return null
        val endpoint =
            if (uri.rawPath.isNullOrEmpty() || uri.rawPath == "/") {
                base.removeSuffix("/") + "/onvif/device_service"
            } else {
                base
            }
        return OnvifDiscoveryCodec.endpoint(endpoint, peer)?.let { Candidate(host, it) }
    }

// Only plain path-based RTSP URLs. Do not accept secrets in query strings or userinfo.
    fun stream(raw: String): String? {
        val value = raw.trim()
        if (value.length > MAX_URI || !CameraProfile.validEndpoint(value)) return null
        val uri = URI.create(value)
        return value.takeIf { uri.rawQuery == null && plainPath(uri) }
    }

    private fun plainPath(uri: URI): Boolean {
        val path = uri.rawPath
        if (path.any { it.code !in FIRST_PRINTABLE..LAST_PRINTABLE || it in "%@;=" }) return false
        return "//" !in path && uri.normalize().rawPath == path && path.split('/').none { it == "." || it == ".." }
    }

    fun profile(
        address: String,
        name: String,
        user: String,
        password: String,
    ): CameraProfile? {
        val endpoint = stream(address) ?: return null
        val record = CameraProfile.of(CameraProfile.newId(), name, endpoint, user, password) ?: return null
        return record.takeIf { CameraStreamPolicy.playbackUri(it) != null }
    }
}
