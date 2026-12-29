package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import myicsee.app.R
import myicsee.app.camera.OnvifMediaCodec.Direction
import java.security.MessageDigest
import java.util.Base64

/** Flips never turn a supported axis into an unsupported one. */
internal data class PtzAxes(
    val mirrorPan: Boolean = false,
    val mirrorTilt: Boolean = false,
) {
    fun apply(input: Direction): Direction =
        when (input) {
            Direction.LEFT -> if (mirrorPan) Direction.RIGHT else input
            Direction.RIGHT -> if (mirrorPan) Direction.LEFT else input
            Direction.UP -> if (mirrorTilt) Direction.DOWN else input
            Direction.DOWN -> if (mirrorTilt) Direction.UP else input
        }
}

/** Local settings cannot select a motor. A newly advertised routing map must be resolved first. */
internal class PtzCalibration(
    context: Context,
    private val cameraId: String,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun axes(key: String) =
        PtzAxes(
            prefs.getBoolean("$cameraId:$key:pan", false),
            prefs.getBoolean("$cameraId:$key:tilt", false),
        )

    fun edit(
        host: Activity,
        key: String,
        motor: XmPtzMotor? = null,
    ): AlertDialog {
        val old = axes(key)
        val form = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            val inset = LiveLayout.dp(host, 16)
            setPadding(inset, inset, inset, inset)
            addView(TextView(host).apply { setText(R.string.ptz20_axes_help) })
        }

        fun choice(label: Int, checked: Boolean, direction: Direction) =
            CheckBox(host).apply {
                setText(label)
                isEnabled = motor?.allows(direction) != false
                isChecked = checked && isEnabled
                form.addView(this)
            }

        val horizontal = choice(R.string.ptz20_pan, old.mirrorPan, Direction.LEFT)
        val vertical = choice(R.string.ptz20_tilt, old.mirrorTilt, Direction.UP)
        return AlertDialog.Builder(host)
            .setTitle(R.string.ptz20_axes)
            .setView(ScrollView(host).apply { addView(form) })
            .setPositiveButton(android.R.string.ok) { _, _ ->
                prefs.edit()
                    .putBoolean("$cameraId:$key:pan", horizontal.isChecked)
                    .putBoolean("$cameraId:$key:tilt", vertical.isChecked)
                    .apply()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    fun saveSpeed(motor: XmPtzMotor, speed: XmPtzSpeed) {
        prefs.edit().putString("$cameraId:${xmKey(motor)}:speed", speed.name).apply()
    }

    fun speed(motor: XmPtzMotor, fallback: XmPtzSpeed): XmPtzSpeed {
        val label = prefs.getString("$cameraId:${xmKey(motor)}:speed", null)
        return XmPtzSpeed.entries.firstOrNull { it.name == label } ?: fallback
    }

    fun read(key: String): String? = prefs.getString("$cameraId:$key", null)

    fun remember(key: String, value: String?) {
        prefs.edit().putString("$cameraId:$key", value).apply()
    }

    companion object {
        private const val PREFS = "ptz_calibration_20"

        // Persist neither service tokens nor raw motor identifiers or preset names in preferences.
        fun tag(vararg values: String): String {
            val encoded = values.joinToString("") { "${it.length}:$it" }.toByteArray(Charsets.UTF_8)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(encoded))
        }

        fun xmKey(motor: XmPtzMotor) =
            tag("xm", motor.source.name, motor.channel.toString(), motor.axes.name)

        fun forget(context: Context, id: String) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val edit = prefs.edit()
            prefs.all.keys.filter { it.startsWith("$id:") }.forEach { edit.remove(it) }
            edit.apply()
        }
    }
}
