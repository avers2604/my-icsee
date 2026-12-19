package myicsee.app.camera

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import myicsee.app.R
import java.io.IOException
import java.net.BindException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketException
import java.net.SocketTimeoutException

/** User-started WS-Discovery and XM discovery on one pinned LAN. No address sweep or authentication. */
internal class OnvifDiscovery(
    private val sockets: SocketProvider = AndroidSockets,
) : AutoCloseable {
    @JvmField var networkHandle = 0L

    @JvmField var responders = 0

    @JvmField var xmVerified = 0

    @JvmField var onvifVerified = 0

    @JvmField var xmRequests = 0

    @JvmField var xmReplyHosts = 0

    @JvmField var vpnActive = false

    @JvmField var xmSent = false

    @JvmField var onvifSent = false

    @JvmField var systemRoute = false

    class Result
        @JvmOverloads
        constructor(
            @JvmField val host: String,
            @JvmField val deviceService: String,
            @JvmField val needsConfirmation: Boolean = false,
        )

    fun interface SocketProvider {
        @Throws(IOException::class)
        fun open(): MulticastSocket

        @Throws(IOException::class)
        fun attach(
            lan: CameraLan,
            socket: DatagramSocket,
        ) {
            lan.network.bindSocket(socket)
        }

        fun routesThrough(
            source: InetAddress,
            destination: InetAddress,
        ) = WifiRoute.systemSelects(source, destination)

        @Throws(IOException::class)
        fun openXm(): DatagramSocket? = null

        @Throws(IOException::class)
        fun openXmSender(): DatagramSocket? = null
    }

    private object AndroidSockets : SocketProvider {
        override fun open() = MulticastSocket(null)

        override fun openXm() = DatagramSocket(null)

        override fun openXmSender() = DatagramSocket(null)
    }

    @Volatile private var closed = false
    private val active = mutableListOf<DatagramSocket>()

    @Synchronized
    private fun own(socket: DatagramSocket) {
        if (closed) throw SocketException("Cancelled")
        active.add(socket)
    }

    @Synchronized
    override fun close() {
        closed = true
        active.forEach(DatagramSocket::close)
        active.clear()
    }

    @Throws(DiscoveryFailure::class)
    fun search(context: Context): List<Result> {
        if (closed) return emptyList()
        val cm =
            context.getSystemService(ConnectivityManager::class.java)
                ?: throw DiscoveryFailure(R.string.discovery_no_lan)
        val lan =
            try {
                CameraLan.available(context, null)
            } catch (_: SecurityException) {
                throw DiscoveryFailure(R.string.discovery_denied)
            }
        networkHandle = lan.handle()
        vpnActive = lan.vpnActive
        return try {
            socketAttempt({ searchError(cm, lan, it) }) {
                WifiDiscoveryLock(context).use { discover(cm, lan) }
            }
        } finally {
            synchronized(this) { active.clear() }
        }
    }

    private fun searchError(
        cm: ConnectivityManager,
        lan: CameraLan,
        failure: Exception,
    ): List<Result> {
        if (closed) return emptyList()
        if (failure is DiscoveryFailure) throw failure
        checkLink(cm, lan)
        val reason =
            when {
                lan.vpnActive -> R.string.discovery_vpn_socket
                failure is SecurityException -> R.string.discovery_denied
                else -> R.string.discovery_socket
            }
        throw DiscoveryFailure(reason)
    }

    private fun discover(
        cm: ConnectivityManager,
        lan: CameraLan,
    ): List<Result> =
        openXm(lan, false).use { fixed ->
            openXm(lan, true).use { sender ->
                val multicast =
                    socketAttempt({
                        if (fixed == null && sender == null) throw it
                        null
                    }) { openOnvif(lan) }
                multicast.use { Exchange(lan, it, fixed, sender).collect(cm) }
            }
        }

    private fun attach(
        lan: CameraLan,
        socket: DatagramSocket,
    ): Boolean {
        val ordinary =
            lan.systemOnly ||
                socketAttempt({
                    if (!lan.vpnActive) throw it
                    true
                }) {
                    sockets.attach(lan, socket)
                    false
                }
        if (ordinary) systemRoute = true
        return ordinary
    }

    private fun openOnvif(lan: CameraLan): MulticastSocket {
        val udp = sockets.open()
        return configure(udp) {
            val local = lan.local.ip
            udp.bind(InetSocketAddress(local, 0))
            attach(lan, udp)
            // If interface selection is unavailable Android still has the bound source.
            socketAttempt({ Unit }) {
                NetworkInterface.getByInetAddress(local)?.let { udp.networkInterface = it }
            }
            udp.timeToLive = 1
            udp
        }
    }

    private inline fun <T> configure(
        socket: DatagramSocket,
        operation: () -> T,
    ): T {
        var success = false
        try {
            own(socket)
            val result = operation()
            success = true
            return result
        } finally {
            if (!success) socket.close()
        }
    }

    private class XmSocket(
        val udp: DatagramSocket,
        val system: Boolean,
    ) : AutoCloseable {
        override fun close() = udp.close()
    }

    // Some cameras reply to the request's source port and others to UDP 34569.
    private fun openXm(
        lan: CameraLan,
        separateSender: Boolean,
    ): XmSocket? =
        socketAttempt({ null }) {
            val opened = if (separateSender) sockets.openXmSender() else sockets.openXm()
            val udp = opened ?: return@socketAttempt null
            configure(udp) {
                udp.broadcast = true
                if (separateSender) {
                    udp.bind(InetSocketAddress(lan.local.ip, 0))
                } else {
                    udp.reuseAddress = true
                    try {
                        udp.bind(InetSocketAddress(XmDiscovery.PORT))
                    } catch (_: BindException) {
                        udp.bind(InetSocketAddress(lan.local.ip, 0))
                    }
                }
                XmSocket(udp, attach(lan, udp))
            }
        }

    private fun sendXm(
        xm: XmSocket,
        local: WifiRoute,
        directed: Boolean,
        versionOne: Boolean,
    ): Boolean =
        socketAttempt({ false }) {
            val broadcast = if (directed) WifiRoute.broadcast(local.ip, local.prefix) else limitedBroadcast
            if (xm.system && !sockets.routesThrough(local.ip, broadcast)) {
                // A VPN can change the default source of an unbound route check. Only try the private
                // subnet broadcast through the socket pinned to the physical address in that case.
                if (!directed ||
                    !ConnectLan.privateV4(broadcast) ||
                    xm.udp.localAddress != local.ip
                ) {
                    return@socketAttempt false
                }
            }
            val request = XmDiscovery.query(versionOne)
            xm.udp.send(DatagramPacket(request, request.size, broadcast, XmDiscovery.PORT))
            xmSent = true
            xmRequests++
            true
        }

    private inner class Exchange(
        private val lan: CameraLan,
        private val multicast: DatagramSocket?,
        private val fixed: XmSocket?,
        private val sender: XmSocket?,
    ) {
        private val listeners =
            mutableListOf<DatagramSocket>().apply {
                addAll(listOfNotNull(multicast, fixed?.udp, sender?.udp))
            }
        private val ids = List(PROBE_COUNT) { OnvifDiscoveryCodec.messageId() }
        private val probes =
            listOf(
                OnvifDiscoveryCodec.probe(ids[0]),
                OnvifDiscoveryCodec.deviceProbe(ids[1]),
                OnvifDiscoveryCodec.generalProbe(ids[2]),
            )
        private val issued = mutableSetOf<String>()
        private val inventory = DiscoveryInventory()
        private val buffer = ByteArray(OnvifDiscoveryCodec.MAX_PACKET + 1)
        private var turn = 0
        private var packetCount = 0

        private val collecting get() =
            !closed &&
                listeners.isNotEmpty() &&
                packetCount < MAX_PACKETS &&
                !inventory.full

        fun collect(cm: ConnectivityManager): List<Result> {
            val start = SystemClock.elapsedRealtime()
            var slot = 0
            while (collecting) {
                checkLink(cm, lan)
                val elapsed = SystemClock.elapsedRealtime() - start
                if (elapsed >= DURATION_MS) break
                if (slot < schedule.size && elapsed >= schedule[slot]) {
                    send(slot)
                    slot++
                }
                if (listeners.isNotEmpty()) listen((DURATION_MS - elapsed).toInt())
            }
            if (closed) return emptyList()
            checkLink(cm, lan)
            return finish()
        }

        private fun send(slot: Int) {
            val index = slot % probes.size
            sendSlot(index, slot >= probes.size)
            val udp = multicast ?: return
            if (udp !in listeners) return
            socketAttempt({ listeners.remove(udp) }) {
                val query = probes[index]
                val packet = DatagramPacket(query, query.size, multicastAddress, DISCOVERY_PORT)
                udp.send(packet)
                onvifSent = true
                issued.add(ids[index])
            }
        }

        // At most one successful XM request per time slot. Keep 34569 listening for both senders.
        private fun sendSlot(
            index: Int,
            directed: Boolean,
        ) {
            val target =
                when {
                    index == 0 -> sender ?: fixed
                    sender == null -> null
                    index == 1 -> fixed
                    else -> fixed ?: sender
                } ?: return
            val v1 = index == 2
            if (deliver(target, directed, v1)) return
            if (sender != null && target !== sender) deliver(sender, true, v1)
        }

        private fun deliver(
            target: XmSocket,
            directed: Boolean,
            v1: Boolean,
        ): Boolean {
            if (target.udp !in listeners) return false
            return sendXm(target, lan.local, directed, v1) || (!directed && sendXm(target, lan.local, true, v1))
        }

        private fun listen(remainingMs: Int) {
            val socket = listeners[turn % listeners.size]
            turn++
            val wait = minOf(POLL_MS / listeners.size, remainingMs)
            val reply =
                socketAttempt({
                    listeners.remove(socket)
                    null
                }) {
                    receive(socket, buffer, wait)
                } ?: return
            packetCount++
            record(reply, socket !== multicast)
        }

        private fun record(
            reply: DatagramPacket,
            fromXm: Boolean,
        ) {
            if (fromXm && !xmSent) return
            val source = reply.address ?: return
            if (!ConnectLan.sameSubnet(lan.local.ip, source, lan.local.prefix)) return
            if (fromXm) {
                inventory.xm(buffer, reply.length, source)
            } else {
                inventory.onvif(buffer, reply.length, source, issued, ids.last())
            }
        }

        private fun finish(): List<Result> {
            responders = inventory.responders
            xmVerified = inventory.xmVerified
            xmReplyHosts = inventory.xmReplyHosts
            onvifVerified = inventory.onvifVerified
            val results = inventory.results()
            if (results.isNotEmpty()) return results
            if (multicast !in listeners && !xmSent) throw IOException("Discovery unavailable")
            val reason =
                when {
                    responders > 0 -> R.string.discovery_unrecognized
                    vpnActive -> R.string.discovery_vpn_empty
                    else -> null
                }
            if (reason != null) throw DiscoveryFailure(reason)
            return results
        }
    }

    companion object {
        const val MAX_RESULTS = 16
        private const val MAX_PACKETS = 64
        private const val DURATION_MS = 6000L
        private const val POLL_MS = 270
        private const val DISCOVERY_PORT = 3702
        private const val PROBE_COUNT = 3
        private val schedule = intArrayOf(0, 350, 800, 1500, 2300, 3400)

        // WS-Discovery IPv4 multicast group, 239.255.255.250.
        private val multicastAddress = InetAddress.getByAddress(byteArrayOf(-17, -1, -1, -6))
        private val limitedBroadcast = InetAddress.getByAddress(byteArrayOf(-1, -1, -1, -1))

        private fun receive(
            socket: DatagramSocket,
            buffer: ByteArray,
            timeout: Int,
        ): DatagramPacket? {
            socket.soTimeout = timeout
            val reply = DatagramPacket(buffer, buffer.size)
            return try {
                socket.receive(reply)
                reply
            } catch (_: SocketTimeoutException) {
                null
            }
        }
    }
}

private inline fun <T> socketAttempt(
    onFailure: (Exception) -> T,
    operation: () -> T,
): T =
    try {
        operation()
    } catch (error: IOException) {
        onFailure(error)
    } catch (error: SecurityException) {
        onFailure(error)
    }

/** Reserve one result for each responding camera before offering alternative service URLs.
 * A single host with many XAddrs must not hide a second camera found only by XM.
 */
internal class DiscoveryInventory {
    private val primary = linkedMapOf<String, OnvifDiscovery.Result>()
    private val alternate = linkedMapOf<String, OnvifDiscovery.Result>()
    private val xmHosts = linkedSetOf<String>()
    private val hints = linkedSetOf<String>()
    private val replies = mutableSetOf<String>()
    private val xmPeers = mutableSetOf<String>()
    val full get() = primary.size >= OnvifDiscovery.MAX_RESULTS
    val responders get() = replies.size
    val onvifVerified get() = primary.size
    val xmVerified get() = xmHosts.size
    val xmReplyHosts get() = xmPeers.size

    fun onvif(
        bytes: ByteArray,
        length: Int,
        source: InetAddress,
        issued: Set<String>,
        generalId: String,
    ) {
        val host = source.hostAddress ?: return
        replies.add(host)
        val endpoints = OnvifDiscoveryCodec.parseReplies(bytes, length, issued, source, generalId, hints)
        for (endpoint in endpoints) {
            val first = primary[host]
            if (first == null && !full) {
                primary[host] = OnvifDiscovery.Result(host, endpoint)
            } else if (first?.deviceService != endpoint && alternate.size < OnvifDiscovery.MAX_RESULTS) {
                alternate.putIfAbsent(endpoint, OnvifDiscovery.Result(host, endpoint))
            }
        }
    }

    fun xm(
        bytes: ByteArray,
        length: Int,
        source: InetAddress,
    ) {
        val host = source.hostAddress ?: return
        replies.add(host)
        xmPeers.add(host)
        if (XmDiscovery.matches(bytes, length, source, hints)) xmHosts.add(host)
    }

    fun results(): List<OnvifDiscovery.Result> {
        val devices = LinkedHashMap(primary)

        fun include(
            host: String,
            hint: Boolean,
        ) {
            if (devices.size < OnvifDiscovery.MAX_RESULTS && host !in devices) {
                devices[host] = OnvifDiscovery.Result(host, "", hint)
            }
        }
        xmHosts.forEach { include(it, false) }
        hints.forEach { include(it, true) }
        return devices.values + alternate.values.take(OnvifDiscovery.MAX_RESULTS - devices.size)
    }
}

private fun checkLink(
    cm: ConnectivityManager,
    lan: CameraLan,
) {
    try {
        lan.check(cm)
    } catch (_: SecurityException) {
        throw DiscoveryFailure(R.string.discovery_denied)
    }
}
