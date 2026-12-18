package myicsee.app.camera

import android.content.Context
import myicsee.core.DetectionZones
import java.util.Base64

private const val MIN_BASE64 = 4

internal sealed interface CameraZoneRead {
    data object Missing : CameraZoneRead

    data object Failed : CameraZoneRead

    data class Ready(
        val zones: DetectionZones,
    ) : CameraZoneRead
}

/** Device-local geometry only. All operations run off the UI thread under the object monitor. */
internal object CameraZoneStore {
    private const val PREFS = "camera_detection_zones_v1"
    private const val MAX_BASE64 = 348

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(
        context: Context,
        id: String,
        lens: Int,
    ): String? {
        if (!CameraProfile.idValid(id) || lens !in 0..1) return null
        val profile = CameraVault(context).read(id) ?: return null
        if (lens == 1 && !profile.hasSecondLens()) return null
        return "$id:$lens"
    }

    @Synchronized
    fun load(
        context: Context,
        id: String,
        lens: Int,
    ): CameraZoneRead =
        try {
            val key = key(context, id, lens)
            if (key == null) {
                CameraZoneRead.Failed
            } else {
                val raw = prefs(context).getString(key, null)
                decode(raw)
            }
        } catch (_: Exception) {
            CameraZoneRead.Failed
        }

    private fun decode(raw: String?): CameraZoneRead {
        if (raw == null) return CameraZoneRead.Missing
        require(raw.length in MIN_BASE64..MAX_BASE64)
        val bytes = Base64.getDecoder().decode(raw)
        require(Base64.getEncoder().encodeToString(bytes) == raw)
        val zones = DetectionZones.decode(bytes)
        return if (zones == null) CameraZoneRead.Failed else CameraZoneRead.Ready(zones)
    }

    @Synchronized
    fun save(
        context: Context,
        id: String,
        lens: Int,
        zones: DetectionZones,
    ): Boolean =
        try {
            val key = key(context, id, lens)
            if (key == null) {
                false
            } else {
                val preferences = prefs(context)
                require(preferences.contains(key) || preferences.all.size < CameraProfile.LIMIT * 2)
                val raw = Base64.getEncoder().encodeToString(zones.encode())
                // Report persistence failure to the editor. The I/O caller needs the actual result.
                check(preferences.edit().putString(key, raw).commit())
                true
            }
        } catch (_: Exception) {
            false
        }

    /** The vault holds this same monitor until camera removal finishes. */
    @Synchronized
    fun delete(
        context: Context,
        id: String,
    ): Boolean =
        try {
            if (!CameraProfile.idValid(id)) {
                false
            } else {
                val preferences = prefs(context)
                if (!preferences.contains("$id:0") && !preferences.contains("$id:1")) {
                    true
                } else {
                    val remove = preferences.edit().remove("$id:0").remove("$id:1")
                    check(remove.commit())
                    true
                }
            }
        } catch (_: Exception) {
            false
        }
}
