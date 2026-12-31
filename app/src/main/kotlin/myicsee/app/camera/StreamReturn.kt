package myicsee.app.camera

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import myicsee.app.R
import java.net.InetAddress

/** An IP or a subnet match by itself never authorises resuming on a replacement LAN. */
internal data class StreamLink(
    val network: Network,
    val ip: InetAddress,
    val prefix: Int,
    val index: Int,
    val remote: Boolean,
    val system: Boolean,
) {
    companion object {
        fun from(lan: CameraLan) =
            StreamLink(lan.network, lan.local.ip, lan.local.prefix, lan.local.index, lan.remote, lan.systemOnly)

        fun current(context: Context, id: String, host: String): StreamLink? {
            val peer = ConnectLan.parsePrivateV4(host) ?: return null
            return runCatching { from(CameraLan.endpoint(context, peer, id)) }.getOrNull()
        }
    }
}

internal fun waitForLiveReturn(error: Int, played: Boolean, automatic: Boolean): Boolean =
    played && automatic && (
        error == R.string.camera_preview_network || error == R.string.home_vpn_lost ||
            RecoveryBudget.transportIssue(error)
    )

/** One late retry per previously playing tile. Initial callback replay is not a network change. */
internal class ReturnGate {
    private var interrupted = false
    private var consumed = false

    fun lost() { interrupted = true }

    fun accept(same: Boolean, paired: Boolean, late: Boolean): Boolean {
        if (consumed || !(same || paired) || !(interrupted || late || paired)) return false
        consumed = true
        return true
    }
}

/** Passive foreground observation, no probes. The tile is removed from the decoder gate while waiting. */
internal class StreamReturn(
    context: Context,
    private val source: WallSource,
    private val old: StreamLink,
    private val restart: (StreamLink?) -> Unit,
) : AutoCloseable {
    private val app = context.applicationContext
    private val manager = app.getSystemService(ConnectivityManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val gate = ReturnGate()
    private var registered = false
    private val expire = Runnable { if (registered) finish(null) }
    private val late = Runnable { checkLink(true) }
    private val settled = Runnable { checkLink(false) }
    private val observer = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = checkSoon()

        override fun onLost(network: Network) {
            if (network == old.network) gate.lost()
            checkSoon()
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = checkSoon()

        override fun onLinkPropertiesChanged(network: Network, props: LinkProperties) = checkSoon()
    }

    private fun checkSoon() {
        if (!registered) return
        main.removeCallbacks(settled)
        main.postDelayed(settled, SETTLE_MS)
    }

    fun start(): Boolean {
        val service = manager ?: return false
        val request = NetworkRequest.Builder().clearCapabilities()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .build()
        try {
            service.registerNetworkCallback(request, observer, main)
        } catch (_: RuntimeException) {
            return false
        }
        registered = true
        if (current() == null) gate.lost()
        main.postDelayed(expire, WINDOW_MS)
        main.postDelayed(late, LATE_MS)
        checkSoon()
        return true
    }

    private fun current() = source.camera.host?.let { StreamLink.current(app, source.camera.id, it) }

    private fun checkLink(late: Boolean) {
        if (!registered) return
        val next = current()
        if (next == null) {
            gate.lost()
            return
        }
        // CameraLan.endpoint revalidates the pin or the explicitly paired local endpoint.
        val paired = old.network != next.network && PairedRoutes.enabled(app, source.camera.id)
        if (next != old && !paired) {
            finish(null)
        } else if (gate.accept(next == old, paired, late)) {
            finish(next)
        }
    }

    private fun finish(link: StreamLink?) {
        close()
        restart(link)
    }

    override fun close() {
        if (!registered) return
        registered = false
        main.removeCallbacks(settled)
        main.removeCallbacks(late)
        main.removeCallbacks(expire)
        runCatching { manager?.unregisterNetworkCallback(observer) }
    }

    private companion object {
        const val SETTLE_MS = 850L
        const val LATE_MS = 30_000L
        const val WINDOW_MS = 300_000L
    }
}
