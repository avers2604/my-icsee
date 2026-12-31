package myicsee.app.camera

import android.app.Activity

/** The SDK-free flavor never loads the native library. */
internal object SdkEntry {
    const val enabled = false

    @Suppress("UNUSED_PARAMETER")
    fun dispatch(host: Activity, camera: CameraProfile, lens: Int, command: CameraCommand, cue: ArchiveCue? = null) = false

    @Suppress("UNUSED_PARAMETER")
    fun dispatch(host: Activity, id: String, lens: Int, command: CameraCommand) = false

    @Suppress("UNUSED_PARAMETER")
    fun summary(host: Activity, camera: CameraProfile) = ""

    @Suppress("UNUSED_PARAMETER")
    fun open(host: Activity, id: String, remote: Boolean = false) = Unit
}
