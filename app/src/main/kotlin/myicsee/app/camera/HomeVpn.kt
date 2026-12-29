package myicsee.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.LinkAddress
import android.net.Network
import android.net.NetworkCapabilities
import android.net.RouteInfo
import android.os.Build
import myicsee.app.R
import java.net.Inet4Address
import java.net.InetAddress

/**
 * User-confirmed access to one saved address over the current Android VPN.
 * Only the requirement for a VPN persists. Losing the approved tunnel or restarting
 * the process must never silently connect to a different LAN with the same addresses.
 */
internal object HomeVpn {
    private const val STORE = "vpn_required_v1"

    class Pin(
        val network: Network,
        val source: LinkAddress,
        private val destination: IpPrefix,
        private val peer: InetAddress,
        private val device: String?,
    ) {
        fun matches(other: Pin?) =
            other != null &&
                peer == other.peer &&
                network == other.network &&
                source == other.source &&
                destination == other.destination &&
                device == other.device
    }

    private val approved = mutableMapOf<String, Pin>()

    fun pin(
        id: String,
        pin: Pin,
    ) {
        approved[id] = pin
    }

    fun settings(context: Context) = context.applicationContext.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    fun selected(
        context: Context,
        id: String,
    ) = settings(context).getBoolean(id, false)

    // Accept an explicit route inside the private block. A catch-all commercial VPN
    // and broad split-default routes are not evidence of access to the user's home.
    @Suppress("ReturnCount") // Reject missing, excluded and non-private destinations separately.
    private fun route(
        routes: List<RouteInfo>,
        peer: InetAddress,
    ): IpPrefix? {
        val candidates = routes.filter { it.matches(peer) }
        val longest = candidates.maxOfOrNull { it.destination.prefixLength } ?: return null
        val best = candidates.filter { it.destination.prefixLength == longest }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            best.any { it.type != RouteInfo.RTN_UNICAST }
        ) {
            return null
        }
        val destination = best.first().destination
        return destination.takeIf { privateRoute(peer, it.address, longest) }
    }

    @Suppress("MagicNumber") // RFC 1918 ranges and IPv4 host routes.
    fun privateRoute(
        peer: InetAddress,
        base: InetAddress,
        prefix: Int,
    ): Boolean {
        if (!ConnectLan.privateV4(peer) || !ConnectLan.privateV4(base)) return false
        val minimum =
            when (peer.address[0].toInt() and 255) {
                10 -> 8
                172 -> 12
                else -> 16
            }
        if (prefix !in minimum..32) return false
        val shift = 32 - prefix

        fun network(ip: InetAddress) =
            java.nio.ByteBuffer
                .wrap(ip.address)
                .int ushr shift
        return network(peer) == network(base) && (prefix >= 31 || ConnectLan.usable(peer, prefix))
    }

    @Suppress("ReturnCount") // No implicit route when any link metadata is missing.
    fun candidate(
        context: Context,
        peer: InetAddress,
    ): Pin? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val active = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(active) ?: return null
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return null
        val link = cm.getLinkProperties(active) ?: return null
        val src = link.linkAddresses.singleOrNull { it.address is Inet4Address } ?: return null
        val ip = src.address
        if (ip == peer) return null
        if (ip.isLoopbackAddress || ip.isAnyLocalAddress || ip.isMulticastAddress) return null
        val prefix = route(link.routes, peer) ?: return null
        return Pin(active, src, prefix, peer, link.interfaceName)
    }

    @SuppressLint("ApplySharedPref")
    @Synchronized
    fun confirm(
        context: Context,
        id: String,
        peer: InetAddress,
        shown: Pin,
    ): Boolean {
        if (!CameraProfile.idValid(id) || !shown.matches(candidate(context, peer))) return false
        if (!settings(context)
                .edit()
                .remove(PairedRoutes.clear(id))
                .putBoolean(id, true)
                .commit()
        ) {
            return false
        }
        approved[id] = shown
        return true
    }

    @SuppressLint("ApplySharedPref")
    @Synchronized
    fun local(
        context: Context,
        id: String,
    ): Boolean {
        approved.remove(id)
        return settings(context)
            .edit()
            .remove(PairedRoutes.clear(id))
            .remove(id)
            .commit()
    }

    @Synchronized
    fun required(
        context: Context,
        id: String?,
        peer: InetAddress,
    ): Pin? {
        if (id == null || !selected(context, id)) return null
        val pin = approved[id]
        if (pin == null || !pin.matches(candidate(context, peer))) {
            approved.remove(id)
            throw DiscoveryFailure(R.string.home_vpn_lost)
        }
        return pin
    }
}
