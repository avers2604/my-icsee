package myicsee.app.camera

import org.json.JSONObject

/** Require explicit support. Missing, malformed and unknown flags stay disabled. */
internal class DvripAlarmAbilities(
    root: Any?,
) {
    @JvmField val siren: Boolean

    @JvmField val light: Boolean

    @JvmField val motion: Boolean

    @JvmField val speaker: Boolean

    @JvmField val white: Boolean

    init {
        val system = root as? JSONObject
        val alarm = system?.optJSONObject("AlarmFunction")
        val other = system?.optJSONObject("OtherFunction")
        siren = alarm.enabled("OneKeyManulAlarm")
        light = other.enabled("AlarmOutUsedAsLed")
        motion = alarm.enabled("MotionDetect")
        speaker = other.enabled("SupportSetVolume")
        white = other.enabled("SupportCameraWhiteLight")
    }

    private fun JSONObject?.enabled(key: String) =
        when (this?.opt(key)) {
            true, 1, 1L, "1", "0x00000001" -> true
            else -> false
        }
}
