package myicsee.app.camera

import myicsee.core.VideoMetrics

/** Single-use video session, main-thread only. The owner supplies a surface and a guarded transport.
 *  A new engine must not start until the previous engine's resources are released.
 *  Diagnostic adapters cancel asynchronously; the owner must await their explicit release callback.
 */
internal interface CameraPlayer : AutoCloseable {
    interface Listener {
        fun onSize(
            width: Int,
            height: Int,
        )

        fun onFirstFrame()

        fun onFailure()

        fun onEnded()
    }

    fun start(listener: Listener)

    fun metrics(): VideoMetrics

    override fun close()
}
