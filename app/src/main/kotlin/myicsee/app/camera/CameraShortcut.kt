package myicsee.app.camera

/** This is a request to show controls, never a request to operate the camera. */
internal enum class CameraShortcut {
    PAN, LIGHT;

    fun offered(lens: Int, onvif: Boolean): Boolean = when (this) {
        PAN -> lens == 0 || (lens == 1 && onvif)
        LIGHT -> lens == 0
    }

    companion object {
        fun read(value: String?, lens: Int, onvif: Boolean, dual: Boolean): CameraShortcut? {
            if (lens !in 0..1 || lens == 1 && !dual) return null
            return entries.firstOrNull { it.name == value && it.offered(lens, onvif) }
        }
    }
}

/** No replay on retry, resume, lens/camera changes, or a late frame from the other stream. */
internal class PendingShortcut(
    private val request: CameraShortcut,
    private val id: String,
    private val lens: Int,
    private val at: Long,
) {
    private var waiting = true

    fun cancel() { waiting = false }

    fun take(cameraId: String, activeLens: Int, renderedLens: Int, now: Long): CameraShortcut? {
        if (!waiting) return null
        if (cameraId != id || activeLens != lens || now - at !in 0L..15_000L) {
            cancel()
            return null
        }
        if (renderedLens != lens) return null
        cancel()
        return request
    }
}
