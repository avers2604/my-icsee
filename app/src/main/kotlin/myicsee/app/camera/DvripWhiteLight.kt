package myicsee.app.camera

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Only a single-channel white LED transition, preserving all other camera settings. */
internal object DvripWhiteLight {
    @JvmStatic fun mode(root: Any?): String? =
        when (val value = DvripLightingStatus.channel(root)?.optJSONObject("WhiteLight")?.opt("WorkMode")) {
            "Open", "Close" -> value as String
            else -> null
        }

    @JvmStatic fun opposite(mode: String?): String? =
        when (mode) {
            "Open" -> "Close"
            "Close" -> "Open"
            else -> null
        }

    @JvmStatic
    @Throws(JSONException::class)
    fun patch(
        root: Any?,
        expected: String?,
        target: String?,
    ): Any? {
        if (expected == null || target == null) return null
        if (opposite(expected) != target || mode(root) != expected) return null
        val copy = if (root is JSONArray) JSONArray(root.toString()) else JSONObject(root.toString())
        val channel = DvripLightingStatus.channel(copy) ?: return null
        channel.getJSONObject("WhiteLight").put("WorkMode", target)
        return copy
    }
}
