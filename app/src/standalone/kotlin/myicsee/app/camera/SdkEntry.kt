package myicsee.app.camera

import android.app.Activity

/** The SDK-free flavor never loads the native library. */
internal object SdkEntry {
    const val enabled = false

    @Suppress("UNUSED_PARAMETER")
    fun open(host: Activity, id: String, remote: Boolean = false) = Unit
}
