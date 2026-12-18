package myicsee.app.camera

/** Keep credentials out of UI and restrict sockets to the configured endpoint. */
internal object CameraStreamPolicy {
    @JvmStatic fun allows(
        p: CameraProfile?,
        host: String?,
        port: Int,
    ): Boolean = p != null && p.host() == host && p.port() == port

    private const val RTSP = "rtsp://"
    private const val BYTE_MASK = 0xff
    private const val LOW_NIBBLE = 0x0f
    private const val HIGH_SHIFT = 4

    @JvmStatic fun playbackUri(p: CameraProfile?): String? =
        when {
            p == null || ':' in p.user -> null
            p.user.isEmpty() -> p.endpoint.takeIf { p.password.isEmpty() }
            else -> RTSP + encode(p.user) + ":" + encode(p.password) + "@" + p.endpoint.removePrefix(RTSP)
        }

    private fun unreserved(c: Char) =
        when (c) {
            in 'A'..'Z', in 'a'..'z', in '0'..'9', '-', '.', '_', '~' -> true
            else -> false
        }

    private fun encode(value: String): String =
        buildString {
            val hex = "0123456789ABCDEF"
            for (byte in value.toByteArray(Charsets.UTF_8)) {
                val n = byte.toInt() and BYTE_MASK
                if (unreserved(n.toChar())) {
                    append(n.toChar())
                } else {
                    append('%')
                    append(hex[n ushr HIGH_SHIFT])
                    append(hex[n and LOW_NIBBLE])
                }
            }
        }
}
