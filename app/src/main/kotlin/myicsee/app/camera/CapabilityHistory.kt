package myicsee.app.camera

import android.content.Context
import myicsee.app.R
import java.text.DateFormat
import java.util.Date

/** Historical responses only. No entry in this list can authorize an operation or choose a route. */
internal enum class ObservedFeature(val label: Int) {
    VIDEO(R.string.history29_live),
    RECORDINGS(R.string.history29_records),
    PLAYBACK(R.string.history29_play),
    LIGHT(R.string.diag_white_light),
    TRACK(R.string.smart_field_tracking),
    PERSON(R.string.smart_field_human),
    MOTION(R.string.sdk24_motion),
    PTZ(R.string.history29_motor),
    TALK(R.string.history29_voice),
    EVENTS(R.string.history29_events),
    SYSTEM(R.string.sdk25_system),
    NIGHT(R.string.smart_field_day_night),
    STORAGE(R.string.diag_storage),
    IMAGE(R.string.diag_image),
    RECORD(R.string.diag_record),
    STREAMS(R.string.sdk25_streams),
    SOUND(R.string.diag_speaker),
    MICROPHONE(R.string.diag_mic),
    OVERLAYS(R.string.camera26_overlay),
    ABILITIES(R.string.sdk24_abilities),
}

internal data class ObservedResponse(
    val sdk: Boolean,
    val port: Int,
    val channel: Int?,
    val feature: ObservedFeature,
    val at: Long,
) {
    fun valid(now: Long) = port in 1..65535 && (channel == null || channel in 0 until 64) && at in 1L..now

    fun name() = listOf(if (sdk) "SDK" else "XM", port, channel ?: -1, feature.name).joinToString("/")

    fun describe(context: Context): String {
        val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(at))
        val source = if (channel == null) context.getString(R.string.history29_device)
            else context.getString(R.string.history29_channel, channel + 1)
        val protocol = if (sdk) "SDK" else "XM"
        return "${context.getString(feature.label)}\n$protocol · $source · $date"
    }
}

/** A bounded set of the last successful responses by transport, port, channel and feature. */
internal object CapabilityLog {
    private const val LIMIT = 64
    fun merge(before: List<ObservedResponse>, after: List<ObservedResponse>, now: Long) =
        (before + after).filter { it.valid(now) }.sortedByDescending { it.at }
            .distinctBy { it.name() }.take(LIMIT)

    fun encode(revision: String, rows: List<ObservedResponse>) =
        rows.joinToString("\n", prefix = "$revision\n") { "${it.name()}/${it.at}" }

    fun read(revision: String, raw: String?, now: Long): List<ObservedResponse> {
        if (raw == null || raw.length > 8192 || revision.isEmpty() || raw.substringBefore('\n') != revision) return emptyList()
        val rows = raw.lineSequence().drop(1).take(LIMIT).mapNotNull { line ->
            val fields = line.split('/')
            if (fields.size != 5 || fields[0] !in listOf("XM", "SDK")) return@mapNotNull null
            val port = fields[1].toIntOrNull() ?: return@mapNotNull null
            val channel = fields[2].toIntOrNull() ?: return@mapNotNull null
            val feature = ObservedFeature.entries.singleOrNull { it.name == fields[3] } ?: return@mapNotNull null
            val at = fields[4].toLongOrNull() ?: return@mapNotNull null
            ObservedResponse(fields[0] == "SDK", port, channel.takeUnless { it == -1 }, feature, at)
        }.toList()
        return merge(emptyList(), rows, now)
    }
}

internal class CapabilityHistory private constructor(
    private val app: Context, private val id: String, private val revision: String,
    private val sdk: Boolean, private val port: Int,
) {
    fun note(feature: ObservedFeature, channel: Int? = null) {
        // An unavailable history store must never abort playback or a controller transaction.
        runCatching {
            synchronized(CapabilityHistory::class.java) {
                if (revision != stamp(app, id)) return
                val now = System.currentTimeMillis()
                val prefs = store(app)
                val old = CapabilityLog.read(revision, prefs.getString(key(id), null), now)
                val row = ObservedResponse(sdk, port, channel, feature, now)
                if (!row.valid(now)) return
                val next = CapabilityLog.merge(old, listOf(row), now)
                prefs.edit().putString(key(id), CapabilityLog.encode(revision, next)).apply()
            }
        }
    }

    companion object {
        private fun key(id: String) = "$id.capHistory29"
        private fun store(context: Context) = context.getSharedPreferences("viewer17", Context.MODE_PRIVATE)
        private fun stamp(context: Context, id: String) = CameraVault(context).controlRevision(id)?.let {
            PtzCalibration.tag("capabilities29", id, it)
        }

        fun begin(context: Context, camera: CameraProfile, sdk: Boolean, port: Int): CapabilityHistory? = runCatching {
            val revision = stamp(context, camera.id) ?: return null
            if (!matchingLiveProfile(camera, CameraVault(context).read(camera.id) ?: return null)) return null
            CapabilityHistory(context.applicationContext, camera.id, revision, sdk, port)
        }.getOrNull()

        fun read(context: Context, camera: CameraProfile): List<ObservedResponse> = runCatching {
            val revision = stamp(context, camera.id) ?: return emptyList()
            if (!matchingLiveProfile(camera, CameraVault(context).read(camera.id) ?: return emptyList())) return emptyList()
            CapabilityLog.read(revision, store(context).getString(key(camera.id), null), System.currentTimeMillis())
        }.getOrDefault(emptyList())

        fun clear(context: Context, id: String) = synchronized(CapabilityHistory::class.java) {
            store(context).edit().remove(key(id)).apply()
        }
    }
}
