package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.net.Network
import android.widget.Toast
import myicsee.app.R

/** A user-verified association, never inferred from lens order. No host or credentials in storage. */
internal data class SdkLensRoute(val lens: Int, val target: SdkRecent, val stamp: String)

internal object SdkLensLinks {
    private fun key(id: String, lens: Int) = "$id.sdkLens29.$lens"
    private fun prefs(context: Context) = context.getSharedPreferences("viewer17", Context.MODE_PRIVATE)

    fun clear(context: Context, id: String) {
        prefs(context).edit().remove(key(id, 0)).remove(key(id, 1)).apply()
    }

    fun encode(scope: String, lens: Int, target: SdkRecent): String {
        require(lens in 0..1)
        val tag = PtzCalibration.tag("sdk-lens-29", scope, lens.toString(), target.encode().toString())
        return "${target.encode()}.$tag"
    }

    fun decode(scope: String?, lens: Int, port: Int, saved: String?): SdkLensRoute? {
        if (scope == null || lens !in 0..1 || saved == null) return null
        val target = SdkRecent.decode(saved.substringBefore('.').toIntOrNull() ?: return null)
        if (target.port != port || encode(scope, lens, target) != saved) return null
        return SdkLensRoute(lens, target, saved)
    }

    fun canBind(current: List<SdkLensRoute>, lens: Int, target: SdkRecent): Boolean =
        lens in 0..1 && current.none { it.lens == lens || it.target == target }

    fun supports(command: CameraCommand, role: PtzViewRole?) = when (command) {
        CameraCommand.PAN -> role == PtzViewRole.MOVING
        CameraCommand.ARCHIVE, CameraCommand.LIGHT, CameraCommand.TALK -> role == null ||
            role == PtzViewRole.MOVING || role == PtzViewRole.OVERVIEW
        else -> false
    }

    private fun role(context: Context, camera: CameraProfile, target: SdkRecent): PtzViewRole? {
        val key = PtzViewRole.key("${camera.host()}:${target.port}", target.channel)
        return PtzViewRole.restore(PtzCalibration(context, camera.id).read(key))
    }

    private fun active(context: Context, camera: CameraProfile, network: Network?): String? {
        if (!camera.hasSecondLens() || network == null || HomeVpn.selected(context, camera.id)) return null
        val recent = SdkRecent.read(context, camera.id)
        if (!SdkAccess.allowed(context, camera.id, recent, network)) return null
        return SdkAccess.scope(context, CameraVault(context).controlRevision(camera.id), network)?.let { camera.id + "/" + it }
    }

    private fun read(context: Context, camera: CameraProfile, scope: String): List<SdkLensRoute> {
        val recent = SdkRecent.read(context, camera.id)
        return (0..1).mapNotNull { lens ->
            decode(scope, lens, recent.port, prefs(context).getString(key(camera.id, lens), null))
        }
    }

    fun resolve(context: Context, camera: CameraProfile, network: Network?, lens: Int, command: CameraCommand): SdkLensRoute? {
        val scope = active(context, camera, network) ?: return null
        val current = read(context, camera, scope)
        val link = current.singleOrNull { it.lens == lens } ?: return null
        if (current.count { it.target == link.target } != 1 || !supports(command, role(context, camera, link.target))) return null
        return link
    }

    fun summary(host: Activity, camera: CameraProfile, network: Network?): String {
        val scope = active(host, camera, network) ?: return host.getString(R.string.camera26_setup)
        val valid = read(host, camera, scope).filter { supports(CameraCommand.ARCHIVE, role(host, camera, it.target)) }
        return describe(host, valid).ifEmpty { host.getString(R.string.camera26_dual) }
    }

    private fun describe(host: Activity, current: List<SdkLensRoute>) = current.joinToString("\n") {
        host.getString(R.string.route29_pair, it.lens + 1, it.target.channel + 1)
    }

    /** Only the currently visible live channel can be bound. Every edit requires a fresh confirmation. */
    fun choose(host: Activity, camera: CameraProfile, target: SdkRecent, ready: () -> Boolean): AlertDialog? {
        fun notice(id: Int) = Toast.makeText(host, id, Toast.LENGTH_LONG).show()
        fun scope(): String? {
            if (!ready() || SdkRecent.read(host, camera.id) != target) return null
            return active(host, camera, SdkEntry.direct(host, camera))
        }
        val initial = scope()
        if (initial == null) {
            notice(R.string.route29_need)
            return null
        }
        val current = read(host, camera, initial)
        val choices = (0..1).filter { canBind(current, it, target) && supports(CameraCommand.ARCHIVE, role(host, camera, target)) }
        val labels = choices.map { host.getString(R.string.route29_confirm, it + 1, target.channel + 1) }.toMutableList()
        if (current.isNotEmpty()) labels.add(host.getString(R.string.route29_clear))
        if (labels.isEmpty()) {
            notice(R.string.route29_composite)
            return null
        }
        val title = host.getString(R.string.route29_title, target.channel + 1) +
            describe(host, current).let { if (it.isEmpty()) "" else "\n$it" }
        val header = android.widget.TextView(host).apply {
            val pad = LiveLayout.dp(host, 16)
            setPadding(pad, pad, pad, pad / 2)
            text = title
        }
        var option = -1
        val dialog = AlertDialog.Builder(host)
            .setCustomTitle(header)
            .setSingleChoiceItems(labels.toTypedArray(), -1) { d, index ->
                option = index
                (d as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
            filterTouchesWhenObscured = true
            isEnabled = false
            setOnClickListener {
                val lens = choices.getOrNull(option)
                if (scope() != initial || read(host, camera, initial) != current || option !in labels.indices) {
                    notice(R.string.route29_need)
                } else if (lens == null) {
                    clear(host, camera.id)
                    notice(R.string.route29_cleared)
                } else if (canBind(current, lens, target) && supports(CameraCommand.ARCHIVE, role(host, camera, target))) {
                    prefs(host).edit().putString(key(camera.id, lens), encode(initial, lens, target)).apply()
                    notice(R.string.route29_saved)
                }
                dialog.dismiss()
            }
        }
        return dialog
    }
}
