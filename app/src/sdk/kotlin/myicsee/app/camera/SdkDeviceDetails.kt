package myicsee.app.camera

import myicsee.app.R
import myicsee.core.ChannelPolicy
import org.json.JSONObject

/** Keep only non-identifying SystemInfo and Simplify.Encode values in the read-only snapshot. */
internal object SdkDeviceDetails {
    private val versions = mapOf(
        "DeviceModel" to R.string.diag_model,
        "SoftWareVersion" to R.string.diag_firmware,
        "HardWareVersion" to R.string.diag_hardware,
    )
    private val token = Regex("[A-Za-z0-9][A-Za-z0-9 ._()+/-]{0,95}")
    private val identifier = Regex("(?i)[a-f0-9]{12,}|(?:[a-f0-9]{2}-){5}[a-f0-9]{2}")
    private val address = Regex("""(?:^|[^0-9])(?:[0-9]{1,3}\.){3}[0-9]{1,3}(?:$|[^0-9])""")
    private val resolution = Regex("[A-Za-z0-9][A-Za-z0-9.*_()+ -]{0,23}")
    private val codec = Regex("[A-Za-z0-9][A-Za-z0-9.()+_-]{0,15}")
    private val profiles = mapOf(
        "MainFormat" to listOf(R.string.sdk25_main_video, R.string.sdk25_main_audio, R.string.sdk25_main_format),
        "ExtraFormat" to listOf(R.string.sdk25_sub_video, R.string.sdk25_sub_audio, R.string.sdk25_sub_format),
    )

    fun sanitize(section: SdkSection, value: JSONObject): JSONObject = JSONObject().apply {
        if (section == SdkSection.SYSTEM) {
            for (key in versions.keys) {
                val label = DiagnosticValues.safeText(value, key)?.trim() ?: continue
                if (label.matches(token) && !identifier.containsMatchIn(label) && !address.containsMatchIn(label) &&
                    label != value.opt("SerialNo") && label != value.opt("Pid")
                ) put(key, label)
            }
            ChannelPolicy.count(value.opt("VideoInChannel"), value.opt("DigChannel"))?.let { put("channels", it) }
        } else if (section == SdkSection.STREAMS) {
            for (key in profiles.keys) {
                val profile = value.optJSONObject(key) ?: continue
                val safe = JSONObject()
                for (field in listOf("VideoEnable", "AudioEnable")) {
                    (profile.opt(field) as? Boolean)?.let { safe.put(field, it) }
                }
                val video = profile.optJSONObject("Video")
                if (video != null && safe.opt("VideoEnable") == true) {
                    for ((name, pattern) in listOf("Compression" to codec, "Resolution" to resolution)) {
                        val label = video.opt(name) as? String ?: continue
                        if (pattern.matches(label) && !identifier.containsMatchIn(label) && !address.containsMatchIn(label)) {
                            safe.put(name, label)
                        }
                    }
                    (video.opt("FPS") as? Int)?.takeIf { it in 1..240 }?.let { safe.put("FPS", it) }
                }
                put(key, safe)
            }
        }
    }

    fun rows(section: SdkSection, data: JSONObject): List<Pair<Int, String>> = buildList {
        if (section == SdkSection.SYSTEM) {
            for ((key, title) in versions) (data.opt(key) as? String)?.let { add(title to it) }
            (data.opt("channels") as? Int)?.let { add(R.string.diag_channels to it.toString()) }
        } else if (section == SdkSection.STREAMS) {
            for ((key, labels) in profiles) {
                val profile = data.optJSONObject(key) ?: continue
                val (video, audio, format) = labels
                (profile.opt("VideoEnable") as? Boolean)?.let { add(video to if (it) "✓" else "−") }
                (profile.opt("AudioEnable") as? Boolean)?.let { add(audio to if (it) "✓" else "−") }
                val details = listOfNotNull(
                    profile.opt("Compression") as? String,
                    profile.opt("Resolution") as? String,
                    (profile.opt("FPS") as? Int)?.let { "$it FPS" },
                )
                if (details.isNotEmpty()) add(format to details.joinToString(" · "))
            }
        }
    }
}
