package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.widget.Toast
import myicsee.app.R
import myicsee.app.camera.OnvifMediaCodec.Preset
import myicsee.core.RecordingPolicy

/** A local role restricts the current channel. It never picks another channel or authorizes a move. */
internal enum class PtzViewRole(val region: PtzRegion) {
    MOVING(PtzRegion.FULL),
    TOP(PtzRegion.TOP),
    BOTTOM(PtzRegion.BOTTOM),
    LEFT(PtzRegion.LEFT),
    RIGHT(PtzRegion.RIGHT),
    OVERVIEW(PtzRegion.OFF),
    ;

    fun allowed(live: Boolean, idle: Boolean, stoppedAfterPan: Boolean): Boolean =
        live && idle && (this == OVERVIEW || stoppedAfterPan)

    companion object {
        fun key(device: String, channel: Int) = PtzCalibration.tag("live-area-28", device, channel.toString())

        fun restore(saved: String?): PtzViewRole? = entries.singleOrNull { it.name == saved }
    }
}

/** Preserve tap order. Re-adding a point moves it to the end of the route. */
internal class PtzRoute(private val count: Int) {
    private val indices = linkedSetOf<Int>()

    fun select(index: Int, checked: Boolean) {
        if (index !in 0 until count) return
        if (checked) indices.add(index) else indices.remove(index)
    }

    fun route() = indices.toIntArray().takeIf { RecordingPolicy.validPatrol(it, count) }

    companion object {
        fun samePreset(expected: Preset, actual: List<Preset>): Boolean =
            actual.singleOrNull { it.token == expected.token }?.name == expected.name
    }
}

internal fun choosePtzRoute(
    activity: Activity,
    names: Array<String>,
    accept: (IntArray, String) -> Unit,
): AlertDialog {
    val plan = PtzRoute(names.size)
    val dialog = AlertDialog.Builder(activity)
        .setTitle(R.string.ptz28_choose)
        .setMultiChoiceItems(names, BooleanArray(names.size)) { _, i, on -> plan.select(i, on) }
        .setPositiveButton(android.R.string.ok, null)
        .setNegativeButton(android.R.string.cancel, null)
        .show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val indices = plan.route()
        if (indices == null) {
            Toast.makeText(activity, R.string.ptz_patrol_select, Toast.LENGTH_SHORT).show()
        } else {
            dialog.dismiss()
            accept(indices, indices.joinToString(" → ") { names[it] })
        }
    }
    return dialog
}

/** One foreground recall. A stalled or sleeping phone cannot dispatch a late command. */
internal class PtzReturn(startedAt: Long, val seconds: Int) {
    private val due = startedAt + seconds * 1000L
    private var consumed = false

    init {
        require(seconds in DELAYS)
    }

    fun left(now: Long) = ((due - now + 999L) / 1000L).coerceIn(0L, seconds.toLong()).toInt()

    fun take(now: Long, live: Boolean): Boolean {
        if (consumed) return false
        consumed = true
        return live && now - due in 0L..1000L
    }

    fun fresh(now: Long) = now - due in 0L..8000L

    companion object {
        val DELAYS = listOf(15, 30, 60)
    }
}

/** One calibration per camera. It is not consent to start tracking. Never store source or motor tokens. */
internal class PtzPairBinding(
    private val calibration: PtzCalibration,
    camera: CameraProfile,
    source: String,
    lens: Int,
) {
    private val label = PtzCalibration.tag("pair28", camera.deviceService, camera.profileToken, source, lens.toString())
    private val key = "pair28"

    private fun fingerprint(motor: String) = PtzCalibration.tag(
        "profile", label, motor, calibration.axes(motor).mirrorPan.toString(),
    )

    fun assigned() = calibration.read(key)?.startsWith("$label.") == true

    fun matches(motor: String) = calibration.read(key) == "$label.${fingerprint(motor)}"

    fun confirm(motor: String) = calibration.remember(key, "$label.${fingerprint(motor)}")

    fun forget() {
        if (assigned()) calibration.remember(key, null)
    }

    companion object {
        fun unambiguous(
            profiles: List<OnvifMediaCodec.Profile>,
            selected: OnvifMediaCodec.Profile,
        ): Boolean {
            val source = selected.sourceToken
            val motor = selected.ptzConfig
            if (source.isBlank() || motor.isBlank() || selected !in profiles) return false
            if (profiles.none { it.sourceToken.isNotBlank() && it.sourceToken != source }) return false
            return profiles.all {
                when {
                    it.sourceToken.isBlank() -> false
                    it.sourceToken != source -> it.ptzConfig != motor
                    else -> it.ptzConfig.isEmpty() || it.ptzConfig == motor
                }
            }
        }
    }
}
