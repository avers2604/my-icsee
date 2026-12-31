package myicsee.app.camera

import com.lib.sdk.bean.HumanDetectionBean
import com.lib.sdk.bean.JsonConfig
import myicsee.app.R
import myicsee.core.RecordingPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Global queries are read-only. Object writes must carry the selected channel in the XM envelope. */
internal enum class SdkSection(val key: String, val title: Int, val global: Boolean = false) {
    SYSTEM(JsonConfig.SYSTEM_INFO, R.string.sdk25_system, true),
    CAPABILITIES(JsonConfig.SYSTEM_FUNCTION, R.string.sdk24_abilities, true),
    CHANNEL(JsonConfig.CHANNEL_SYSTEM_FUNCTION, R.string.sdk24_channel_abilities, true),
    LIGHT(JsonConfig.WHITE_LIGHT, R.string.diag_white_light),
    TRACK(JsonConfig.CFG_DETECT_TRACK, R.string.smart_field_tracking),
    PERSON(JsonConfig.DETECT_HUMAN_DETECTION, R.string.sdk24_rules),
    MOTION(JsonConfig.DETECT_MOTIONDETECT, R.string.sdk24_motion),
    BLIND(JsonConfig.DETECT_BLINDDETECT, R.string.camera26_blind),
    LOSS(JsonConfig.DETECT_LOSSDETECT, R.string.camera26_loss),
    OVERLAYS(JsonConfig.CFG_WIDEOWIDGET, R.string.camera26_overlay),
    NIGHT(JsonConfig.CAMERA_PARAMEX, R.string.smart_field_day_night),
    IMAGE("AVEnc.VideoColor", R.string.diag_image),
    ORIENTATION(JsonConfig.CAMERA_PARAM, R.string.sdk25_orientation),
    STREAMS(JsonConfig.SIMPLIFY_ENCODE, R.string.sdk25_streams),
    RECORD(JsonConfig.RECORD, R.string.diag_record),
    SPEAKER(JsonConfig.CFG_DEV_HORN_VOLUME, R.string.diag_speaker),
    MIC("fVideo.InVolume", R.string.diag_mic),
    MIC_ALT(JsonConfig.CFG_DEV_MIC_VOLUME, R.string.diag_mic_alt),
    STORAGE(JsonConfig.STORAGE_INFO, R.string.diag_storage, true),
    ROUTE(JsonConfig.WIFI_ROUTE_INFO, R.string.sdk24_network_state, true),
    NETWORK(JsonConfig.NET_DHCP, R.string.sdk24_dhcp, true);

    fun nameAt(channel: Int) = if (global) key else "$key.[$channel]"
}

internal data class SdkField(
    val title: Int,
    val value: Int,
    val bounds: IntRange,
    val slot: Int = 0,
    val writable: Boolean = true,
    val mask: String? = null,
    val patch: (Int) -> Any?,
)

internal class SdkSnapshot private constructor(
    val section: SdkSection,
    val channel: Int,
    val data: Any,
    private val scoped: Boolean,
) {
    companion object {
        const val MAX_BYTES = 131072

        fun read(section: SdkSection, channel: Int, json: String): SdkSnapshot? {
            if (channel !in 0..255 || json.length !in 2..MAX_BYTES) return null
            return runCatching {
                val envelope = JSONObject(json)
                if (envelope.has("Ret") && envelope.opt("Ret") != 100) return null
                val name = section.nameAt(channel)
                val echoed = envelope.opt("Name") ?: name
                if (echoed != name || !envelope.has(name)) return null
                val body = envelope.get(name)
                if (body !is JSONObject && body !is JSONArray) return null
                // WifiRouteInfo may contain hardware addresses. Retain only the three status fields.
                val safe = if (section == SdkSection.SYSTEM || section == SdkSection.STREAMS) {
                    SdkDeviceDetails.sanitize(section, DiagnosticValues.channel(body) ?: return null)
                } else if (section == SdkSection.ROUTE) {
                    if (body !is JSONObject) return null
                    JSONObject().apply {
                        val wifi = body.opt("WlanStatus") as? Boolean
                        val cable = body.opt("Eth0Status") as? Boolean
                        val level = body.opt("SignalLevel") as? Int
                        if (wifi != null) put("WlanStatus", wifi)
                        if (cable != null) put("Eth0Status", cable)
                        if (wifi == true && level != null && level in 0..100) put("SignalLevel", level)
                    }
                } else body
                SdkSnapshot(section, channel, safe, !section.global && envelope.opt("Name") == name)
            }.getOrNull()
        }
    }

    private val obj get() = data as? JSONObject

    /** Build the vendor JSON envelope without a logging serializer or any response metadata. */
    fun change(expected: SdkField, target: Int, abilities: DvripAlarmAbilities?): String? {
        if (!scoped || section.global || !expected.writable || target == expected.value) return null
        val current = fields(abilities).singleOrNull { it.matches(expected) } ?: return null
        if (!current.writable || target !in current.bounds || current.value != expected.value) return null
        val newValue = current.patch(target) ?: return null
        val name = section.nameAt(channel)
        val wire = JSONObject().put("Name", name).put("SessionID", "0x01").put(name, newValue).toString()
        return wire.takeIf { verifies(it, current, target, abilities) }
    }

    fun verifies(json: String, expected: SdkField, target: Int, abilities: DvripAlarmAbilities?): Boolean {
        val after = read(section, channel, json) ?: return false
        return after.scoped && after.fields(abilities).singleOrNull { it.matches(expected) }?.value == target
    }

    private fun SdkField.matches(other: SdkField) = title == other.title && slot == other.slot && bounds == other.bounds && mask == other.mask

    fun fields(abilities: DvripAlarmAbilities?): List<SdkField> = buildList {
        val value = obj
        if (section.global) return@buildList
        if (value != null && (section == SdkSection.BLIND || section == SdkSection.LOSS)) {
            // Reject ambiguous integer flags and retain all schedules, masks and alarm actions.
            val enabled = value.opt("Enable") as? Boolean
            if (enabled != null) add(SdkField(section.title, if (enabled) 1 else 0, 0..1, writable = scoped) {
                JSONObject(value.toString()).put("Enable", it == 1)
            })
        }
        if (section == SdkSection.OVERLAYS && value != null) {
            for ((owner, field, title) in overlayFlags) {
                val row = value.optJSONObject(owner) ?: continue
                val enabled = row.opt(field) as? Boolean ?: continue
                add(SdkField(title, if (enabled) 1 else 0, 0..1, writable = scoped) { target ->
                    JSONObject(value.toString()).apply { getJSONObject(owner).put(field, target == 1) }
                })
            }
        }
        if (section == SdkSection.ORIENTATION && value != null) {
            for ((key, title) in orientationFlags) {
                val current = when (value.opt(key)) {
                    "0x00000000" -> 0
                    "0x00000001" -> 1
                    else -> continue
                }
                add(SdkField(title, current, 0..1, writable = scoped) {
                    JSONObject(value.toString()).put(key, if (it == 1) "0x00000001" else "0x00000000")
                })
            }
        }
        if (section == SdkSection.LIGHT && value != null) {
            val mode = when (value.opt("WorkMode")) {
                "Open" -> 1
                "Close" -> 0
                else -> null
            }
            if (mode != null) add(SdkField(R.string.sdk24_lamp, mode, 0..1, writable = scoped) {
                JSONObject(value.toString()).put("WorkMode", if (it == 1) "Open" else "Close")
            })
        }
        if (section == SdkSection.NIGHT && value != null) {
            val mode = DvripWhiteLight.mode(value)
            if (mode != null) add(SdkField(R.string.sdk24_lamp, if (mode == "Open") 1 else 0, 0..1, writable = scoped) {
                DvripWhiteLight.patch(value, mode, if (it == 1) "Open" else "Close")
            })
        }
        if (section == SdkSection.PERSON && value != null) {
            val rules = value.optJSONArray("PedRules")
            if (rules != null && rules.length() in 1..16) {
                for (i in 0 until rules.length()) {
                    val rule = rules.optJSONObject(i) ?: continue
                    val flag = rule.opt("Enable") as? Boolean ?: continue
                    val title = when (rule.opt("RuleType")) {
                        HumanDetectionBean.IA_TRIPWIRE -> R.string.sdk24_line
                        HumanDetectionBean.IA_PERIMETER -> R.string.sdk24_area
                        else -> continue
                    }
                    add(SdkField(title, if (flag) 1 else 0, 0..1, i + 1, scoped) {
                        JSONObject(value.toString()).apply {
                            getJSONArray("PedRules").getJSONObject(i).put("Enable", it == 1)
                        }
                    })
                }
            }
        }
        if (section == SdkSection.RECORD && scoped && value != null) addAll(scheduleFields(value))
        for ((key, label) in labels) {
            if (key.section.key != section.key) continue
            // The SDK already addressed one channel. The existing image codec expects an outer channel array.
            val image = section == SdkSection.IMAGE
            val wrapped = if (image) JSONArray().put(data) else data
            val number = key.read(wrapped) ?: continue
            add(SdkField(label, number, key.min..key.max, writable = scoped && key.allowedBy(abilities)) { target ->
                val updated = key.patch(wrapped, number, target)
                if (image) (updated as? JSONArray)?.opt(0) else updated
            })
        }
    }

    /** Keep each time mask and the enabled flag intact. Only edit existing, non-overlapping intervals. */
    private fun scheduleFields(value: JSONObject): List<SdkField> = buildList {
        val times = value.optJSONArray("TimeSection") ?: return@buildList
        val masks = value.optJSONArray("Mask") ?: return@buildList
        if (times.length() != 7 || masks.length() != 7) return@buildList
        for (day in 0..6) {
            val row = times.optJSONArray(day) ?: continue
            val flags = masks.optJSONArray(day) ?: continue
            if (row.length() !in 1..16 || flags.length() != row.length()) continue
            val slots = (0 until row.length()).mapNotNull { RecordingPolicy.section(row.opt(it)) }
            if (slots.size != row.length()) continue
            for ((index, interval) in slots.withIndex()) {
                if (!interval.enabled) continue
                val mask = flags.opt(index) as? String ?: continue
                if (!mask.matches(Regex("0[xX][0-9a-fA-F]{1,8}"))) continue
                val others = slots.filterIndexed { i, other -> i != index && other.enabled }
                if (others.any { it.start < interval.end && it.end > interval.start }) continue
                val left = others.filter { it.end <= interval.start }.maxOfOrNull { it.end } ?: 0
                val right = others.filter { it.start >= interval.end }.minOfOrNull { it.start } ?: 86400
                val slot = day * 16 + index + 1
                fun updated(start: Int, end: Int) = JSONObject(value.toString()).apply {
                    getJSONArray("TimeSection").getJSONArray(day).put(index, "1 " + time(start) + "-" + time(end))
                }
                add(SdkField(R.string.sdk24_start_time, interval.start, left until interval.end, slot, mask = mask) {
                    updated(it, interval.end)
                })
                add(SdkField(R.string.sdk24_end_time, interval.end, (interval.start + 1)..right, slot, mask = mask) {
                    updated(interval.start, it)
                })
            }
        }
    }

    fun observations(): List<Pair<Int, String>> = buildList {
        val obj = this@SdkSnapshot.obj
        when (section) {
            SdkSection.SYSTEM, SdkSection.STREAMS -> {
                if (obj != null) addAll(SdkDeviceDetails.rows(section, obj))
            }
            SdkSection.CAPABILITIES -> {
                for ((group, flags) in deviceFlags) {
                    val part = obj?.optJSONObject(group) ?: continue
                    flags.forEach { (key, title) -> flag(part.opt(key))?.let { add(title to it) } }
                }
            }
            SdkSection.CHANNEL -> {
                for ((key, title) in channelFlags) {
                    flag(obj?.optJSONArray(key)?.opt(channel))?.let { add(title to it) }
                }
            }
            SdkSection.MIC_ALT -> DiagnosticValues.channel(data)?.let {
                DiagnosticValues.number(it, "LeftVolume", 0, 100)?.let { n -> add(R.string.diag_left to n.toString()) }
                DiagnosticValues.number(it, "RightVolume", 0, 100)?.let { n -> add(R.string.diag_right to n.toString()) }
            }
            SdkSection.STORAGE -> DiagnosticValues.storage(data)?.let {
                add(R.string.diag_total to it.totalMb.toString())
                add(R.string.diag_free to it.freeMb.toString())
                add(R.string.diag_used to (it.totalMb - it.freeMb).toString())
            }
            SdkSection.ROUTE -> {
                flag(obj?.opt("WlanStatus"))?.let { add(R.string.route22_wifi to it) }
                flag(obj?.opt("Eth0Status"))?.let { add(R.string.sdk24_cable to it) }
                (obj?.opt("SignalLevel") as? Int)?.let { add(R.string.sdk24_signal to it.toString()) }
            }
            SdkSection.NETWORK -> {
                val rows = data as? JSONArray ?: JSONArray().put(obj)
                if (rows.length() in 1..8) for (i in 0 until rows.length()) {
                    val row = rows.optJSONObject(i) ?: continue
                    flag(row.opt("Enable"))?.let { add(R.string.sdk24_dhcp to "#${i + 1}  $it") }
                }
            }
            SdkSection.RECORD -> {
                val table = obj?.optJSONArray("TimeSection") ?: return@buildList
                if (table.length() != 7) return@buildList
                for (day in 0..6) {
                    val row = table.optJSONArray(day) ?: continue
                    if (row.length() !in 1..16) continue
                    val sections = (0 until row.length()).mapNotNull { RecordingPolicy.section(row.opt(it)) }
                    if (sections.size != row.length()) continue
                    val ranges = sections.filter { it.enabled }.joinToString(", ") { time(it.start) + "–" + time(it.end) }
                    add(R.string.sdk24_schedule_row to "#${day + 1}  ${ranges.ifEmpty { "—" }}")
                }
            }
            else -> Unit
        }
    }

    private fun time(value: Int) = String.format(Locale.ROOT, "%02d:%02d:%02d", value / 3600, value / 60 % 60, value % 60)

    private fun flag(value: Any?): String? = when (value) {
        true, 1, "1", "0x00000001" -> "✓"
        false, 0, "0", "0x00000000" -> "−"
        else -> null
    }
}

private val overlayFlags = listOf(
    Triple("TimeTitleAttribute", "EncodeBlend", R.string.camera26_clock_stream),
    Triple("TimeTitleAttribute", "PreviewBlend", R.string.camera26_clock_preview),
    Triple("ChannelTitleAttribute", "EncodeBlend", R.string.camera26_name_stream),
    Triple("ChannelTitleAttribute", "PreviewBlend", R.string.camera26_name_preview),
)

private val orientationFlags = mapOf(
    "PictureMirror" to R.string.sdk25_mirror,
    "PictureFlip" to R.string.sdk25_flip,
)

private val deviceFlags = mapOf(
    "OtherFunction" to mapOf(
        "SupportCameraWhiteLight" to R.string.sdk24_lamp,
        "SupportSetVolume" to R.string.diag_speaker,
        "AlarmOutUsedAsLed" to R.string.smart_field_alarm_light,
        "SupportIPCTalk" to R.string.quick_talk,
        "SupportPTZDirectionControl" to R.string.player_ptz,
    ),
    "AlarmFunction" to mapOf(
        "MotionDetect" to R.string.smart_field_motion,
        "PEAInHumanPed" to R.string.smart_field_human,
        "OneKeyManulAlarm" to R.string.smart_field_beep,
        "IntellAlertAlarm" to R.string.sdk24_motion,
    ),
)

private val channelFlags = mapOf(
    "SupportIPCTalk" to R.string.quick_talk,
    "SupportPTZDirectionControl" to R.string.player_ptz,
    "SupportCameraWhiteLight" to R.string.sdk24_lamp,
    "SupportPeaInHumanPed" to R.string.smart_field_human,
    "SupportSetVolume" to R.string.diag_speaker,
    "IntellAlertAlarm" to R.string.sdk24_motion,
)

private val labels = mapOf(
    DvripSmartField.TRACKING to R.string.smart_field_tracking,
    DvripSmartField.RETURN_TIME to R.string.smart_field_return,
    DvripSmartField.HUMAN to R.string.smart_field_human,
    DvripSmartField.BOX to R.string.smart_field_box,
    DvripSmartField.MOTION to R.string.smart_field_motion,
    DvripSmartField.SENSITIVITY to R.string.smart_field_sensitivity,
    DvripSmartField.BEEP to R.string.smart_field_beep,
    DvripSmartField.ALARM_LIGHT to R.string.smart_field_alarm_light,
    DvripSmartField.MOTION_RECORD_SECONDS to R.string.diag_alarm_record_seconds,
    DvripSmartField.ALARM_LIGHT_SECONDS to R.string.diag_alarm_light_seconds,
    DvripSmartField.WHITE_BRIGHTNESS to R.string.diag_white_brightness,
    DvripSmartField.WHITE_SECONDS to R.string.diag_white_seconds,
    DvripSmartField.NIGHT_VISION to R.string.smart_field_night_vision,
    DvripSmartField.NIGHT_ENHANCE to R.string.smart_field_night_enhance,
    DvripSmartField.DAY_NIGHT to R.string.smart_field_day_night,
    DvripSmartField.PRE_RECORD to R.string.diag_prerecord,
    DvripSmartField.FILE_LENGTH to R.string.diag_filelength,
    DvripSmartField.RECORD_MODE to R.string.diag_mode,
    DvripSmartField.BRIGHTNESS to R.string.diag_brightness,
    DvripSmartField.CONTRAST to R.string.diag_contrast,
    DvripSmartField.SATURATION to R.string.diag_saturation,
    DvripSmartField.HUE to R.string.diag_hue,
    DvripSmartField.SHARPNESS to R.string.diag_sharpness,
    DvripSmartField.SPEAKER_VOLUME to R.string.diag_paired_volume,
    DvripSmartField.MIC_VOLUME to R.string.diag_paired_volume,
)
