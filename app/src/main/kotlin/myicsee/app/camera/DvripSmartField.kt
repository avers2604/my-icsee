package myicsee.app.camera

import myicsee.app.camera.DvripLightingWire.Section
import myicsee.core.CameraTuning
import myicsee.core.RecordingPolicy
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val MAX_IMAGE_SECTIONS = 8
private const val MIN_RETURN_SECONDS = 3
private const val MAX_RETURN_SECONDS = 1800
private const val MAX_SENSITIVITY = 6
private const val LAST_SWITCH_MODE = 3
private const val MAX_PRE_RECORD_SECONDS = 30
private const val MAX_FILE_MINUTES = 120
private const val MAX_PERCENT = 100
private const val MAX_SHARPNESS = 15
private const val MIN_LATCH_SECONDS = 5
private const val MAX_LATCH_SECONDS = 300
private const val MAX_ALARM_SECONDS = 120

/** Closed allowlist of known fields. The bounds below are specific to each field on the wire. */
internal enum class DvripSmartField(
    @JvmField val section: Section,
    @JvmField val key: String,
    @JvmField val bool: Boolean,
    @JvmField val min: Int,
    @JvmField val max: Int,
    @JvmField val nested: Boolean,
) {
    TRACKING(Section.TRACK, "Enable", false, 0, 1, false),
    RETURN_TIME(Section.TRACK, "ReturnTime", false, MIN_RETURN_SECONDS, MAX_RETURN_SECONDS, false),
    HUMAN(Section.HUMAN, "Enable", true, 0, 1, false),
    BOX(Section.HUMAN, "ShowTrack", true, 0, 1, false),
    MOTION(Section.MOTION, "Enable", true, 0, 1, false),
    SENSITIVITY(Section.MOTION, "Level", false, 1, MAX_SENSITIVITY, false),
    BEEP(Section.MOTION, "BeepEnable", true, 0, 1, true),
    ALARM_LIGHT(Section.MOTION, "AlarmOutEnable", true, 0, 1, true),
    NIGHT_VISION(Section.EXTENDED, "OpenDNC", true, 0, 1, false),
    NIGHT_ENHANCE(Section.EXTENDED, "NightEnhance", true, 0, 1, false),
    DAY_NIGHT(Section.EXTENDED, "SwitchMode", false, 0, LAST_SWITCH_MODE, false),
    PRE_RECORD(Section.RECORD, "PreRecord", false, 0, MAX_PRE_RECORD_SECONDS, false),
    FILE_LENGTH(Section.RECORD, "PacketLength", false, 1, MAX_FILE_MINUTES, false),
    RECORD_MODE(Section.RECORD, "RecordMode", false, 0, 2, false),
    BRIGHTNESS(Section.IMAGE, "Brightness", false, 0, MAX_PERCENT, false),
    CONTRAST(Section.IMAGE, "Contrast", false, 0, MAX_PERCENT, false),
    SATURATION(Section.IMAGE, "Saturation", false, 0, MAX_PERCENT, false),
    HUE(Section.IMAGE, "Hue", false, 0, MAX_PERCENT, false),
    SHARPNESS(Section.IMAGE, "Acutance", false, 0, MAX_SHARPNESS, false),
    SPEAKER_VOLUME(Section.SPEAKER, "LeftVolume", false, 0, MAX_PERCENT, false),
    MIC_VOLUME(Section.MIC, "LeftVolume", false, 1, MAX_PERCENT, false),
    MOTION_RECORD_SECONDS(Section.MOTION, "RecordLatch", false, MIN_LATCH_SECONDS, MAX_LATCH_SECONDS, true),
    ALARM_LIGHT_SECONDS(Section.MOTION, "AlarmOutLatch", false, 1, MAX_ALARM_SECONDS, true),
    WHITE_BRIGHTNESS(Section.WHITE, "Brightness", false, 1, MAX_PERCENT, false),
    WHITE_SECONDS(Section.WHITE, "Duration", false, MIN_LATCH_SECONDS, MAX_LATCH_SECONDS, false),
    ;

    fun valid(value: Int) = value in min..max

    fun toggle() = min == 0 && max == 1

    private fun pairedVolume() = this == SPEAKER_VOLUME || this == MIC_VOLUME

    fun requiresAbility() = !allowedBy(null)

    fun allowedBy(abilities: DvripAlarmAbilities?) =
        when (this) {
            ALARM_LIGHT, ALARM_LIGHT_SECONDS -> abilities?.light == true
            MOTION_RECORD_SECONDS -> abilities?.motion == true
            SPEAKER_VOLUME -> abilities?.speaker == true
            WHITE_BRIGHTNESS, WHITE_SECONDS -> abilities?.white == true
            else -> true
        }

    private fun fields(root: Any?): JSONObject? {
        if (section == Section.IMAGE) {
            val rows = (root as? JSONArray)?.takeIf { it.length() == 1 }?.optJSONArray(0)
            return rows
                ?.takeIf { it.length() in 1..MAX_IMAGE_SECTIONS }
                ?.optJSONObject(
                    0,
                )?.optJSONObject("VideoColorParam")
        }
        val channel = DvripLightingStatus.channel(root) ?: return null
        return when {
            this == DAY_NIGHT -> DvripLightingStatus.channel(channel.opt("DayNightSwitch"))
            this == WHITE_SECONDS -> channel.optJSONObject("MoveTrigLight")
            nested -> channel.optJSONObject("EventHandler")
            else -> channel
        }
    }

    fun read(root: Any?): Int? {
        val obj = fields(root) ?: return null
        val value = obj.opt(key)
        return when {
            this == RECORD_MODE -> RecordingPolicy.mode(value)
            this == SHARPNESS -> CameraTuning.sharpness(value)
            pairedVolume() -> CameraTuning.pairedVolume(value, obj.opt("RightVolume"), min)
            bool -> (value as? Boolean)?.let { if (it) 1 else 0 }
            value is Int -> value.takeIf(::valid)
            value is Long -> value.takeIf { it in min.toLong()..max.toLong() }?.toInt()
            else -> null
        }
    }

    @Throws(JSONException::class)
    fun patch(
        root: Any?,
        expected: Int,
        target: Int,
    ): Any? {
        if (!valid(expected) || !valid(target) || expected == target) return null
        if (read(root) != expected) return null
        val copy = if (root is JSONArray) JSONArray(root.toString()) else JSONObject(root.toString())
        val destination = fields(copy) ?: return null
        return if (update(destination, expected, target)) copy else null
    }

    private fun update(
        destination: JSONObject,
        expected: Int,
        target: Int,
    ): Boolean {
        when {
            this == RECORD_MODE -> destination.put(key, RecordingPolicy.wireMode(target))
            this == SHARPNESS -> {
                val packed = CameraTuning.patchSharpness(destination.opt(key), expected, target) ?: return false
                destination.put(key, packed)
            }
            pairedVolume() -> destination.put(key, target).put("RightVolume", target)
            bool -> destination.put(key, target == 1)
            else -> destination.put(key, target)
        }
        return true
    }
}
