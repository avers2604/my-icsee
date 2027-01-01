package myicsee.app.camera

import android.app.Activity
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network

internal object SdkEntry {
    const val enabled = true
    const val REMOTE = "sdk_remote"
    const val LENS = "sdk_verified_lens"
    const val STAMP = "sdk_verified_link"
    const val COMMAND = "camera_command"

    fun dispatch(host: Activity, camera: CameraProfile, lens: Int, command: CameraCommand, cue: ArchiveCue? = null): Boolean {
        if (CloudProvider.AVAILABLE || HomeVpn.selected(host, camera.id)) return false
        val recent = SdkRecent.read(host, camera.id)
        val route = direct(host, camera)
        val allowed = SdkAccess.allowed(host, camera.id, recent, route)
        val link = if (camera.hasSecondLens()) SdkLensLinks.resolve(host, camera, route, lens, command) else null
        if (link != null && !matchingLiveProfile(camera, CameraVault(host).read(camera.id) ?: return false)) return false
        if (cue != null && (command != CameraCommand.ARCHIVE || cue.channel != (link?.target ?: recent).channel)) return false
        if (link == null && !SdkAccess.route(command, lens, camera.hasSecondLens(), route != null, allowed)) return false
        host.startActivity(
            Intent(host, SdkCameraActivity::class.java)
                .putExtra(CloudRouter.ID, camera.id)
                .putExtra(COMMAND, command.name)
                .apply {
                    if (link != null) {
                        putExtra(LENS, link.lens)
                        putExtra(STAMP, link.stamp)
                    }
                    if (cue != null) {
                        putExtra(CameraPreviewActivity.EXTRA_ARCHIVE_CHANNEL, cue.channel)
                        putExtra(CameraPreviewActivity.EXTRA_ARCHIVE_DAY, cue.at.toLocalDate().toEpochDay())
                        putExtra(EventArchiveLink.SECOND_OF_DAY, cue.at.toLocalTime().toSecondOfDay())
                    }
                },
        )
        return true
    }

    fun dispatch(host: Activity, id: String, lens: Int, command: CameraCommand): Boolean =
        CameraVault(host).read(id)?.let { dispatch(host, it, lens, command) } ?: false

    fun summary(host: Activity, camera: CameraProfile): String {
        val route = direct(host, camera) ?: return host.getString(myicsee.app.R.string.camera26_vpn)
        val recent = SdkRecent.read(host, camera.id)
        return when {
            !SdkAccess.allowed(host, camera.id, recent, route) -> host.getString(myicsee.app.R.string.camera26_setup)
            camera.hasSecondLens() -> SdkLensLinks.summary(host, camera, route)
            else -> host.getString(myicsee.app.R.string.camera26_verified, recent.channel + 1, recent.port)
        }
    }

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
