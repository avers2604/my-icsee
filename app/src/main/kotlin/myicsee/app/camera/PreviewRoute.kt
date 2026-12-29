package myicsee.app.camera

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import myicsee.core.PreviewSessionEpoch

/** A change of Wi-Fi invalidates playback. Never reconnect to the same IP on a different LAN. */
internal class PreviewRoute(
    private val context: Context,
    private val lost: () -> Unit,
) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private val epoch = PreviewSessionEpoch()
    private var owner: ConnectivityManager? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    var network: Network? = null
        private set

    fun watch(
        camera: CameraProfile,
        expected: Network?,
    ): Network? {
        val current = CameraReachability.network(context, camera) ?: return null
        if (expected != null && current != expected) return null
        if (callback == null) {
            val manager = checkNotNull(context.getSystemService(ConnectivityManager::class.java))
            val ticket = epoch.begin()
            val listener =
                object : ConnectivityManager.NetworkCallback() {
                    override fun onLost(network: Network) {
                        if (network == current) main.post { if (epoch.isCurrent(ticket)) lost() }
                    }

                    override fun onAvailable(network: Network) = checkRoute()

                    override fun onCapabilitiesChanged(
                        network: Network,
                        capabilities: NetworkCapabilities,
                    ) = checkRoute()

                    override fun onLinkPropertiesChanged(
                        network: Network,
                        properties: LinkProperties,
                    ) = checkRoute()

                    private fun checkRoute() {
                        main.post {
                            if (epoch.isCurrent(ticket) &&
                                current != CameraReachability.network(context, camera)
                            ) {
                                lost()
                            }
                        }
                    }
                }
            val request =
                NetworkRequest
                    .Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build()
            val peer = ConnectLan.parsePrivateV4(camera.host())
            val home = peer?.let { PairedRoutes.local(context, camera.id, it) }
            if (HomeVpn.selected(context, camera.id) && home == null) {
                manager.registerDefaultNetworkCallback(listener)
            } else {
                manager.registerNetworkCallback(request, listener)
            }
            owner = manager
            callback = listener
            network = current
        }
        return current.takeIf { it == network }
    }

    override fun close() {
        epoch.invalidate()
        val manager = owner
        val listener = callback
        network = null
        callback = null
        owner = null
        if (listener != null) runCatching { manager?.unregisterNetworkCallback(listener) }
    }
}
