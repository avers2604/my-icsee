package myicsee.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import myicsee.core.DiscoveredCamera
import myicsee.core.DiscoveryParser

class OnvifDiscovery(context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    suspend fun scan(): List<DiscoveredCamera> = withContext(Dispatchers.IO) {
        val wifi = connectivity.allNetworks.firstOrNull {
            connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        } ?: error("Wi-Fi not available")
        val id = UUID.randomUUID().toString()
        val probe = """<?xml version="1.0" encoding="UTF-8"?>
<s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope" xmlns:a="http://schemas.xmlsoap.org/ws/2004/08/addressing" xmlns:d="http://schemas.xmlsoap.org/ws/2005/04/discovery" xmlns:dn="http://www.onvif.org/ver10/network/wsdl">
<s:Header><a:MessageID>urn:uuid:$id</a:MessageID><a:To>urn:schemas-xmlsoap-org:ws:2005:04:discovery</a:To><a:Action>http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</a:Action></s:Header>
<s:Body><d:Probe><d:Types>dn:NetworkVideoTransmitter</d:Types></d:Probe></s:Body></s:Envelope>""".toByteArray()
        val found = linkedSetOf<DiscoveredCamera>()
        DatagramSocket().use { socket ->
            wifi.bindSocket(socket)
            socket.soTimeout = 250
            socket.send(DatagramPacket(probe, probe.size, InetAddress.getByName("239.255.255.250"), 3702))
            val deadline = SystemClock.elapsedRealtime() + 3000
            val buffer = ByteArray(32769)
            while (SystemClock.elapsedRealtime() < deadline && found.size < 64) {
                ensureActive()
                val packet = DatagramPacket(buffer, buffer.size)
                try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                val source = packet.address.hostAddress ?: continue
                found.addAll(DiscoveryParser.parse(packet.data.copyOf(packet.length), source).take(64 - found.size))
            }
        }
        found.toList()
    }
}
