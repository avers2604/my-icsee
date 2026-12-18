package myicsee.core
import java.net.URI

private const val FIRST_VISIBLE = 33
private const val FRAME_TIMEOUT_MS = 15000
private const val HEADER_LAST = 39
private const val HEADER_LIMIT = 40
private const val HTTPS_PORT = 443
private const val HTTP_PORT = 80
private const val LAST_VISIBLE = 126
private const val LIVE_TIMEOUT_MS = 30000
private const val MAX_EDGE = 8192
private const val MAX_PIXELS = 16_000_000L
private const val MAX_URI = 512
private const val MIN_JPEG_BYTES = 6
private const val SNAPSHOT_TIMEOUT_MS = 18000

enum class PreviewMode(
    val deadlineMs: Long,
    val repeatable: Boolean,
) {
    STILL(FRAME_TIMEOUT_MS.toLong(), true),
    LIVE(LIVE_TIMEOUT_MS.toLong(), false),
    JPEG(SNAPSHOT_TIMEOUT_MS.toLong(), false),
}

object SnapshotPolicy {
    const val MAX_BYTES = 2 * 1024 * 1024

    @JvmStatic fun endpoint(
        raw: String,
        media: String,
    ): String? =
        runCatching {
            require(raw.length in 1..MAX_URI && raw.all { it.code in FIRST_VISIBLE..LAST_VISIBLE })
            val a = URI(raw)
            val b = URI(media)

            fun port(u: URI) =
                if (u.port == -1) {
                    if (u.scheme == "https") {
                        HTTPS_PORT
                    } else {
                        HTTP_PORT
                    }
                } else {
                    u.port
                }
            require(
                a.scheme in
                    setOf(
                        "http",
                        "https",
                    ) &&
                    a.scheme == b.scheme &&
                    a.host != null &&
                    a.host == b.host &&
                    port(a) == port(b),
            )
            require(
                a.rawUserInfo == null &&
                    a.rawFragment == null &&
                    a.rawAuthority == a.host + (if (a.port == -1) "" else ":" + a.port),
            )
            require(a.rawPath?.startsWith("/") == true && a.rawPath.length >= 2)
            a.toASCIIString()
        }.getOrNull()

    @JvmStatic fun jpeg(bytes: ByteArray): Boolean =
        bytes.size in MIN_JPEG_BYTES..MAX_BYTES &&
            bytes[0] == (-1).toByte() &&
            bytes[1] == (-HEADER_LIMIT).toByte() &&
            bytes[bytes.lastIndex - 1] == (-1).toByte() &&
            bytes.last() == (-HEADER_LAST).toByte()

    @JvmStatic fun dimensions(
        width: Int,
        height: Int,
    ): Boolean = width in 1..MAX_EDGE && height in 1..MAX_EDGE && width.toLong() * height <= MAX_PIXELS
}
