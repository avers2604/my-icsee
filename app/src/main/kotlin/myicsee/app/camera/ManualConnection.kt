package myicsee.app.camera

import java.net.URI

/** Parsing is local. Never resolve a name or probe an address while typing. */
internal object ManualConnection {
    fun onvif(raw: String): Candidate? {
        val value = raw.trim()
        if (value.isEmpty() || value.length > 512) return null
        val base = if ("://" in value) value else "http://$value"
        val uri = runCatching { URI(base) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        val peer = ConnectLan.parsePrivateV4(host) ?: return null
        val endpoint = if (uri.rawPath.isNullOrEmpty() || uri.rawPath == "/") {
            base.removeSuffix("/") + "/onvif/device_service"
        } else base
        return Candidate(host, OnvifDiscoveryCodec.endpoint(endpoint, peer) ?: return null)
    }

    // Only plain path-based RTSP URLs. Do not accept secrets in query strings or userinfo.
    fun stream(raw: String): String? {
        val value = raw.trim()
        if (value.length > 512 || !CameraProfile.validEndpoint(value)) return null
        val uri = URI.create(value)
        if (uri.rawQuery != null || uri.rawPath.any { it.code !in 33..126 } ||
            uri.rawPath.contains("//") || uri.normalize().rawPath != uri.rawPath ||
            uri.rawPath.split('/').any { it == "." || it == ".." } ||
            uri.rawPath.any { it in "%@;=" }) return null
        return value
    }

    fun profile(address: String, name: String, user: String, password: String): CameraProfile? {
        val endpoint = stream(address) ?: return null
        val record = CameraProfile.of(CameraProfile.newId(), name, endpoint, user, password) ?: return null
        return record.takeIf { CameraStreamPolicy.playbackUri(it) != null }
    }
}
