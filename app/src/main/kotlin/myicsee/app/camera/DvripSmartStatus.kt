package myicsee.app.camera

import org.json.JSONException

/** Preserve unknown states across the UI. The siren and auxiliary light require separate capabilities. */
internal class DvripSmartStatus(
    track: Any?,
    person: Any?,
    detect: Any?,
    extended: Any?,
    system: Any?,
) {
    constructor(track: Any?, person: Any?, detect: Any?) : this(track, person, detect, null, null)

    @JvmField val abilities = DvripAlarmAbilities(system)

    @JvmField val nightVision = DvripSmartField.NIGHT_VISION.read(extended)

    @JvmField val nightEnhance = DvripSmartField.NIGHT_ENHANCE.read(extended)

    @JvmField val dayNight = DvripSmartField.DAY_NIGHT.read(extended)

    @JvmField val tracking = DvripSmartField.TRACKING.read(track)

    @JvmField val returnTime = DvripSmartField.RETURN_TIME.read(track)

    @JvmField val human = DvripSmartField.HUMAN.read(person)?.let { it == 1 }

    @JvmField val box = DvripSmartField.BOX.read(person)?.let { it == 1 }

    @JvmField val motion = DvripSmartField.MOTION.read(detect)?.let { it == 1 }

    @JvmField val sensitivity = DvripSmartField.SENSITIVITY.read(detect)

    @JvmField val beep = DvripSmartField.BEEP.read(detect)?.let { it == 1 }

    @JvmField val alarmLight = DvripSmartField.ALARM_LIGHT.read(detect)?.let { it == 1 }

    private fun Boolean.asNumber() = if (this) 1 else 0

    fun value(field: DvripSmartField): Int? =
        when (field) {
            DvripSmartField.TRACKING -> tracking
            DvripSmartField.RETURN_TIME -> returnTime
            DvripSmartField.HUMAN -> human?.asNumber()
            DvripSmartField.BOX -> box?.asNumber()
            DvripSmartField.MOTION -> motion?.asNumber()
            DvripSmartField.SENSITIVITY -> sensitivity
            DvripSmartField.BEEP -> beep?.asNumber()
            DvripSmartField.ALARM_LIGHT -> alarmLight?.takeIf { abilities.light }?.asNumber()
            DvripSmartField.NIGHT_VISION -> nightVision
            DvripSmartField.NIGHT_ENHANCE -> nightEnhance
            DvripSmartField.DAY_NIGHT -> dayNight
            else -> null
        }

    companion object {
        @JvmStatic fun tracking(root: Any?) = DvripSmartField.TRACKING.read(root)

        @JvmStatic
        @Throws(JSONException::class)
        fun patchTracking(
            fresh: Any?,
            expected: Int,
            target: Int,
        ) = DvripSmartField.TRACKING.patch(fresh, expected, target)
    }
}
