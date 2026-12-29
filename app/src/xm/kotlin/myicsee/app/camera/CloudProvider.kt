package myicsee.app.camera

internal object CloudProvider {
    const val AVAILABLE = true

    fun create(): CloudPlayback? = CloudEngine()
}
