package myicsee.app.camera

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** Route only on a user-initiated live open. Never retry a failed local login via the vendor. */
internal object CloudRouter {
    const val ID = "camera_id"

    fun eligible(
        integrated: Boolean,
        consent: Boolean,
        vpnOnly: Boolean,
        local: Boolean,
        internet: Boolean,
    ) = integrated && consent && !vpnOnly && !local && internet

    fun online(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun maybeStart(
        activity: Activity,
        camera: CameraProfile,
    ): Boolean {
        if (!CloudProvider.AVAILABLE || HomeVpn.selected(activity, camera.id)) return false
        val binding = CameraVault(activity).cloud.find(camera) ?: return false
        val start =
            eligible(
                CloudProvider.AVAILABLE,
                binding.auto,
                HomeVpn.selected(activity, camera.id),
                CameraReachability.network(activity, camera) != null,
                online(activity),
            )
        if (start) {
            SdkEntry.open(activity, camera.id, remote = true)
        }
        return start
    }

    fun target(
        context: Context,
        id: String?,
    ): CloudTarget? {
        if (!CloudProvider.AVAILABLE || !online(context)) return null
        val vault = CameraVault(context)
        return vault.read(id)?.let { camera ->
            val link = vault.cloud.find(camera)
            if (link?.auto == true &&
                !HomeVpn.selected(context, camera.id) &&
                CameraReachability.network(context, camera) == null
            ) {
                val login = try {
                    CameraVault.controlLogin(context, camera)
                } catch (_: ControlReviewRequired) {
                    return null
                }
                CloudTarget(link.serial, login.user, login.password, link.channel)
            } else {
                null
            }
        }
    }
}
