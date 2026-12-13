package myicsee.app.camera

/** Keep credentials out of UI and restrict sockets to the configured endpoint. */
internal object CameraStreamPolicy {
    @JvmStatic fun allows(p: CameraProfile?, host: String?, port: Int): Boolean =
        p != null && p.host() == host && p.port() == port

    @JvmStatic fun playbackUri(p: CameraProfile?): String? {
        if (p == null || ':' in p.user || (p.user.isEmpty() && p.password.isNotEmpty())) return null
        if (p.user.isEmpty()) return p.endpoint
        return "rtsp://" + encode(p.user) + ":" + encode(p.password) + "@" + p.endpoint.substring(7)
    }

    private fun encode(value: String): String = buildString {
        val hex = "0123456789ABCDEF"
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val n = byte.toInt() and 255
            if (n in 65..90 || n in 97..122 || n in 48..57 || n == 45 || n == 46 || n == 95 || n == 126) append(n.toChar())
            else { append('%'); append(hex[n ushr 4]); append(hex[n and 15]) }
        }
    }
}
