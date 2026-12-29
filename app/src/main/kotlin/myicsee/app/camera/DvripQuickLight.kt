package myicsee.app.camera

import org.json.JSONArray
import org.json.JSONObject

/** OneKeyOpenWL is a Boolean switch. Never translate it to a day/night or WhiteLight.WorkMode edit. */
internal object DvripQuickLight {
    const val INSPECT_INFO = 3
    const val INSPECT_SUPPORT = 4
    const val FRESH = 3
    const val WRITE = 4
    private const val KEY = "OneKeyOpenWL"

    fun value(root: Any?) = DvripLightingStatus.channel(root)?.opt(KEY) as? Boolean

    fun supported(
        channels: Int?,
        system: Any?,
    ): Boolean {
        if (channels != 1) return false
        val other = (system as? JSONObject)?.optJSONObject("OtherFunction")
        return when (other?.opt(KEY)) {
            true, 1, 1L, "1", "0x00000001" -> true
            else -> false
        }
    }

    /** The returned section belongs to the caller. The inspected snapshot is never modified. */
    fun patch(
        fresh: Any?,
        expected: Boolean,
        channels: Int?,
        system: Any?,
    ): Any? {
        if (!supported(channels, system) || value(fresh) != expected) return null
        val copy: Any = if (fresh is JSONArray) JSONArray(fresh.toString()) else JSONObject(fresh.toString())
        val channel = DvripLightingStatus.channel(copy) ?: return null
        channel.put(KEY, !expected)
        return copy
    }
}
