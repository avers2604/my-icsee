package myicsee.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.net.Network
import java.net.InetAddress

/** An explicitly approved pair of routes for one camera. Never identify a network by its subnet alone. */
internal object PairedRoutes {
    private const val PREFIX = "pair:"

    data class Local(
        val network: Network,
        val ip: InetAddress,
        val length: Int,
        val peer: InetAddress,
    )

    private val direct = mutableMapOf<String, Local>()

    fun enabled(
        context: Context,
        id: String,
    ) = HomeVpn.settings(context).getBoolean(PREFIX + id, false)

    private fun directLink(
        lan: CameraLan,
        peer: InetAddress,
    ): Local? = if (lan.systemOnly) null else Local(lan.network, lan.local.ip, lan.local.prefix, peer)

    fun visible(
        context: Context,
        peer: InetAddress,
    ): Local? =
        runCatching { CameraLan.available(context, peer) }
            .getOrNull()
            ?.takeUnless { it.systemOnly }
            ?.let { Local(it.network, it.local.ip, it.local.prefix, peer) }

    @SuppressLint("ApplySharedPref")
    fun approve(
        context: Context,
        id: String,
        local: Local,
        vpn: HomeVpn.Pin,
    ): Boolean =
        synchronized(HomeVpn) {
            if (!CameraProfile.idValid(id) || local != visible(context, local.peer)) return@synchronized false
            if (!vpn.matches(HomeVpn.candidate(context, local.peer))) return@synchronized false
            val saved =
                HomeVpn
                    .settings(context)
                    .edit()
                    .putBoolean(id, true)
                    .putBoolean(PREFIX + id, true)
                    .commit()
            if (saved) {
                direct[id] = local
                HomeVpn.pin(id, vpn)
            }
            saved
        }

    fun clear(id: String): String {
        direct.remove(id)
        return PREFIX + id
    }

    fun local(
        context: Context,
        id: String?,
        peer: InetAddress,
    ): CameraLan? =
        synchronized(HomeVpn) {
            if (id == null || !enabled(context, id)) return@synchronized null
            val approved = direct[id] ?: return@synchronized null
            val lan = runCatching { CameraLan.available(context, peer) }.getOrNull()
            val actual = lan?.let { directLink(it, peer) }
            if (actual != approved) {
                direct.remove(id)
                null
            } else {
                lan
            }
        }
}

internal fun approvedAlternative(
    context: Context,
    camera: CameraProfile,
    lost: Network?,
): Network? {
    if (lost == null || !PairedRoutes.enabled(context, camera.id)) return null
    return CameraReachability.network(context, camera)?.takeUnless { it == lost }
}
