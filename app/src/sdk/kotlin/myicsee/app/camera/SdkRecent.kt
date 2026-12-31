package myicsee.app.camera

import android.content.Context

/** Only a verified channel and port, keyed like other per-camera preferences deleted by CameraVault. */
internal data class SdkRecent(val port: Int = 34567, val channel: Int = 0) {
    init { require(port in 1..65535 && channel in 0 until CloudLink.CHANNELS) }

    fun encode(): Int = (port shl 8) or channel

    fun remember(context: Context, id: String) {
        if (!CameraProfile.idValid(id)) return
        context.getSharedPreferences("viewer17", Context.MODE_PRIVATE).edit()
            .putInt(key(id), encode()).apply()
    }

    companion object {
        private fun key(id: String) = "$id.xmLocalChannel"
        fun decode(word: Int): SdkRecent {
            val port = word ushr 8
            val channel = word and 255
            if (port !in 1..65535 || channel !in 0 until CloudLink.CHANNELS) return SdkRecent()
            return SdkRecent(port, channel)
        }

        fun read(context: Context, id: String) = runCatching {
            require(CameraProfile.idValid(id))
            decode(context.getSharedPreferences("viewer17", Context.MODE_PRIVATE).getInt(key(id), 0))
        }.getOrDefault(SdkRecent())

        fun canSwitch(current: Int, target: Int, busy: Boolean, stopping: Boolean, online: Boolean) =
            online && !busy && !stopping && current != target &&
                current in 0 until CloudLink.CHANNELS && target in 0 until CloudLink.CHANNELS
    }
}
