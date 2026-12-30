package myicsee.app.camera

import android.app.Activity
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network

internal object SdkEntry {
    const val enabled = true
    const val REMOTE = "sdk_remote"

    fun open(host: Activity, id: String, remote: Boolean = false) {
        if (remote && !CloudProvider.AVAILABLE) return
        host.startActivity(
            Intent(host, SdkCameraActivity::class.java)
                .putExtra(CloudRouter.ID, id)
                .putExtra(REMOTE, remote),
        )
    }

    /** The native SDK cannot use Android's per-socket binding. Never override a user-selected VPN. */
    fun direct(host: Activity, camera: CameraProfile): Network? = runCatching {
        val peer = ConnectLan.parsePrivateV4(camera.host()) ?: return null
        val route = CameraLan.endpoint(host, peer, camera.id)
        val active = host.getSystemService(ConnectivityManager::class.java)?.activeNetwork
        route.network.takeIf {
            usable(it == active, route.vpnActive, route.remote, route.requireBinding, route.systemOnly)
        }
    }.getOrNull()

    fun usable(active: Boolean, vpn: Boolean, remote: Boolean, bound: Boolean, systemOnly: Boolean) =
        active && !vpn && !remote && !bound && !systemOnly

    fun device(ip: String, port: String): String? {
        if (ConnectLan.parsePrivateV4(ip) == null || !port.matches(Regex("[1-9][0-9]{0,4}"))) return null
        return if (port.toInt() in 1..65535) "$ip:$port" else null
    }

    fun channel(text: String): Int? =
        text.takeIf { it.matches(Regex("[1-9][0-9]?")) }?.toInt()
            ?.takeIf { it in 1..CloudLink.CHANNELS }?.minus(1)
}
