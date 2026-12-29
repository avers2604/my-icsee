package myicsee.app.camera

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.Network
import android.net.NetworkCapabilities
import myicsee.app.R
import java.net.InetAddress

internal const val LOCAL_ACCESS = "android.permission.ACCESS_LOCAL_NETWORK"

internal fun localAccessGranted(context: Context): Boolean =
    Build.VERSION.SDK_INT < 37 || context.applicationInfo.targetSdkVersion < 37 ||
        context.checkSelfPermission(LOCAL_ACCESS) == PackageManager.PERMISSION_GRANTED

/** Direct camera sockets only. Android and the VPN retain control over access to each network. */
internal class CameraLan private constructor(
    @JvmField val network: Network,
    @JvmField val local: WifiRoute,
    @JvmField val vpnActive: Boolean,
    private val link: LinkAddress?,
    val remote: Boolean = false,
    val requireBinding: Boolean = false,
) {
    @JvmField val systemOnly = link == null

    private constructor(network: Network, link: LinkAddress, vpn: Boolean) :
        this(network, WifiRoute(link.address, link.prefixLength, -1), vpn, link)

    fun handle(): Long {
        if (!systemOnly) return network.networkHandle
        return network.networkHandle xor (local.index.toLong() shl Int.SIZE_BITS) xor local.ip.hashCode().toLong() xor
            local.prefix.toLong()
    }

    /** Revalidate the pinned link, not the current default. */
    @Throws(DiscoveryFailure::class)
    fun check(cm: ConnectivityManager) {
        val caps = cm.getNetworkCapabilities(network)
        val valid =
            if (systemOnly) {
                network == cm.activeNetwork && vpn(caps) && local.present()
            } else {
                direct(caps) && cm.getLinkProperties(network)?.linkAddresses?.contains(link) == true
            }
        if (!valid) throw DiscoveryFailure(R.string.discovery_changed)
    }

    companion object {
        /** Only saved-profile transports use this entry. Discovery and setup stay on the LAN. */
        fun endpoint(
            context: Context,
            peer: InetAddress,
            cameraId: String?,
        ): CameraLan {
            if (!localAccessGranted(context)) throw DiscoveryFailure(R.string.lan_needed)
            val local = PairedRoutes.local(context, cameraId, peer)
            if (local != null) {
                return CameraLan(local.network, local.local, local.vpnActive, local.link, requireBinding = true)
            }
            val pin = HomeVpn.required(context, cameraId, peer)
            return if (pin == null) {
                available(context, peer)
            } else {
                val src = pin.source
                CameraLan(pin.network, WifiRoute(src.address, src.prefixLength, -1), true, src, remote = true)
            }
        }

        @JvmStatic
        @Throws(DiscoveryFailure::class)
        fun available(
            context: Context,
            peer: InetAddress?,
        ): CameraLan {
            if (!localAccessGranted(context)) throw DiscoveryFailure(R.string.lan_needed)
            val cm =
                context.getSystemService(ConnectivityManager::class.java)
                    ?: throw DiscoveryFailure(R.string.discovery_no_lan)
            return try {
                select(cm, peer)
            } catch (failure: DiscoveryFailure) {
                if (failure.messageRes != R.string.discovery_vpn_lan &&
                    failure.messageRes != R.string.discovery_no_ipv4
                ) {
                    throw failure
                }
                hiddenWifi(context, cm, peer) ?: throw failure
            }
        }

        // A VPN here identifies the session. Never bind a camera socket to the VPN.
        private fun hiddenWifi(
            context: Context,
            cm: ConnectivityManager,
            peer: InetAddress?,
        ): CameraLan? {
            val anchor = cm.activeNetwork ?: return null
            val caps = cm.getNetworkCapabilities(anchor) ?: return null
            if (!vpn(caps)) return null
            val route = WifiRoute.find(context, caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) ?: return null
            if (peer != null && !ConnectLan.sameSubnet(route.ip, peer, route.prefix)) return null
            return CameraLan(anchor, route, true, null)
        }

        private fun vpn(caps: NetworkCapabilities?) = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true

        private fun direct(caps: NetworkCapabilities?) =
            caps != null &&
                isDirect(
                    vpn(caps),
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
                )

        @JvmStatic
        fun isDirect(
            vpn: Boolean,
            wifi: Boolean,
            ethernet: Boolean,
            cellular: Boolean,
        ) = !vpn && !cellular && (wifi || ethernet)

        private fun address(
            cm: ConnectivityManager,
            network: Network,
            peer: InetAddress?,
        ): LinkAddress? =
            cm.getLinkProperties(network)?.linkAddresses?.firstOrNull {
                if (peer == null) {
                    ConnectLan.usable(it.address, it.prefixLength)
                } else {
                    ConnectLan.sameSubnet(it.address, peer, it.prefixLength)
                }
            }

        @JvmStatic
        @Throws(DiscoveryFailure::class)
        fun select(
            cm: ConnectivityManager?,
            peer: InetAddress?,
        ): CameraLan {
            if (cm == null) throw DiscoveryFailure(R.string.discovery_no_lan)
            val active = cm.activeNetwork
            val caps = active?.let(cm::getNetworkCapabilities)
            if (active != null && direct(caps)) {
                val local = address(cm, active, peer) ?: throw DiscoveryFailure(R.string.discovery_no_ipv4)
                return CameraLan(active, local, false)
            }
            return secondary(cm, peer, vpn(caps))
        }

        // One synchronous lookup, including Android 11. Never change the process route.
        @Suppress("DEPRECATION")
        private fun secondary(
            cm: ConnectivityManager,
            peer: InetAddress?,
            vpnActive: Boolean,
        ): CameraLan {
            val physical = cm.allNetworks.distinct().filter { direct(cm.getNetworkCapabilities(it)) }
            val candidates =
                physical.mapNotNull { net ->
                    address(cm, net, peer)?.let { CameraLan(net, it, vpnActive) }
                }
            val error =
                when {
                    candidates.size > 1 -> R.string.discovery_ambiguous
                    physical.isNotEmpty() -> R.string.discovery_no_ipv4
                    vpnActive -> R.string.discovery_vpn_lan
                    else -> R.string.discovery_no_lan
                }
            return candidates.singleOrNull() ?: throw DiscoveryFailure(error)
        }

        @JvmStatic
        @Throws(DiscoveryFailure::class)
        fun requireNetwork(
            context: Context,
            handle: Long,
        ): Network {
            val lan = available(context, null)
            if (lan.handle() != handle) throw DiscoveryFailure(R.string.discovery_changed)
            return lan.network
        }
    }
}
