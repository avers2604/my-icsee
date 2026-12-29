package myicsee.app.camera

import android.app.Activity
import android.widget.FrameLayout

internal class CloudTarget(
    val serial: String,
    val user: String,
    val password: String,
    val channel: Int,
)

internal enum class CloudEvent { CONNECTING, PLAYING, DENIED, UNAVAILABLE, ERROR }

internal interface CloudPlayback : AutoCloseable {
    fun start(
        activity: Activity,
        surface: FrameLayout,
        target: CloudTarget,
        notify: (CloudEvent) -> Unit,
    )

    override fun close()
}
