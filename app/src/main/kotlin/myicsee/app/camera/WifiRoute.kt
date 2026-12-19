package myicsee.app.camera

import android.content.Context
import android.net.wifi.WifiManager
import java.io.IOException
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A VPN may hide the Android Wi-Fi Network. Only accept one corroborated Wi-Fi interface. */
internal class WifiRoute(
    @JvmField val ip: InetAddress,
    @JvmField val prefix: Int,
    @JvmField val index: Int,
) {
    fun present(): Boolean =
        ifAvailable {
            val nic = NetworkInterface.getByInetAddress(ip)
            nic != null &&
                nic.index == index &&
                physical(nic) &&
                nic.interfaceAddresses.any { it.address == ip && it.networkPrefixLength.toInt() == prefix }
        } ?: false

    companion object {
        private val names = Regex("(wlan|swlan|wifi)[0-9]+")

        private inline fun <T> ifAvailable(block: () -> T): T? =
            try {
                block()
            } catch (_: IOException) {
                null
            } catch (_: RuntimeException) {
                null
            }

        @Suppress("DEPRECATION")
        private fun reportedIp(context: Context): Int =
            ifAvailable {
                context.applicationContext
                    .getSystemService(WifiManager::class.java)
                    ?.connectionInfo
                    ?.ipAddress
            } ?: 0

        private fun physical(nic: NetworkInterface) =
            names.matches(nic.name) && nic.isUp && !nic.isPointToPoint && !nic.isLoopback

        @JvmStatic
        fun accepts(
            name: String?,
            ip: InetAddress?,
            prefix: Int,
            reported: Int,
            wifiTransport: Boolean,
        ): Boolean {
            if (name == null || !names.matches(name)) return false
            if (ip == null || !ConnectLan.usable(ip, prefix)) return false
            if (reported == 0) return wifiTransport
            return reported == ByteBuffer.wrap(ip.address).order(ByteOrder.LITTLE_ENDIAN).int
        }

        @JvmStatic
        fun find(
            context: Context,
            wifiTransport: Boolean,
        ): WifiRoute? =
            ifAvailable {
                val reported = reportedIp(context)
                val all = NetworkInterface.getNetworkInterfaces() ?: return@ifAvailable null
                all
                    .asSequence()
                    .filter(::physical)
                    .flatMap { nic ->
                        nic.interfaceAddresses.asSequence().mapNotNull { entry ->
                            val ip = entry.address
                            val prefix = entry.networkPrefixLength.toInt()
                            if (accepts(
                                    nic.name,
                                    ip,
                                    prefix,
                                    reported,
                                    wifiTransport,
                                )
                            ) {
                                WifiRoute(ip, prefix, nic.index)
                            } else {
                                null
                            }
                        }
                    }.singleOrNull()
            }

        @JvmStatic
        @Throws(UnknownHostException::class)
        fun broadcast(
            local: InetAddress,
            prefix: Int,
        ): InetAddress {
            val raw = local.address
            if (raw.size != ConnectLan.V4_BYTES || prefix !in ConnectLan.prefixes) throw UnknownHostException()
            val address = ByteBuffer.wrap(raw)
            address.putInt(0, address.getInt(0) or (-1 ushr prefix))
            return InetAddress.getByAddress(raw)
        }

        /** Only ask Android for its selected source, without sending a datagram. */
        @JvmStatic
        fun systemSelects(
            local: InetAddress,
            peer: InetAddress,
        ): Boolean =
            ifAvailable {
                DatagramSocket().use { probe ->
                    probe.broadcast = true
                    probe.connect(InetSocketAddress(peer, XmDiscovery.PORT))
                    local == probe.localAddress
                }
            } ?: false
    }
}
