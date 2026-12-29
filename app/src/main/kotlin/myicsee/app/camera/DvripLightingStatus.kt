package myicsee.app.camera

import org.json.JSONArray
import org.json.JSONObject

/** Observed fields only. An NVR or multi-channel array cannot select a default lens. */
internal class DvripLightingStatus private constructor(
    @JvmField val white: String?,
    @JvmField val dayNight: String?,
    @JvmField val legacy: String?,
    @JvmField val paramRead: Boolean,
    @JvmField val paramExRead: Boolean,
    @JvmField val quickWhite: Boolean?,
) {
    companion object {
        private val token = Regex("[A-Za-z0-9_ .-]{1,32}")

        @JvmStatic fun channel(value: Any?): JSONObject? =
            when (value) {
                is JSONArray -> value.takeIf { it.length() == 1 }?.optJSONObject(0)
                is JSONObject -> value
                else -> null
            }

        private fun observed(value: Any?): String? =
            when (value) {
                is String, is Number, is Boolean -> value.toString().takeIf(token::matches)
                else -> null
            }

        @JvmStatic
        @JvmOverloads
        fun from(
            param: JSONObject?,
            ex: JSONObject?,
            quickSupported: Boolean = false,
        ) = DvripLightingStatus(
            observed(ex?.optJSONObject("WhiteLight")?.opt("WorkMode")),
            observed(channel(ex?.opt("DayNightSwitch"))?.opt("SwitchMode")),
            observed(param?.opt("DayNightColor")),
            param != null,
            ex != null,
            if (quickSupported) DvripQuickLight.value(ex) else null,
        )
    }
}
