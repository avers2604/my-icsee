package myicsee.app.camera

import android.content.Context
import android.net.Network
import myicsee.app.R
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket

/** Only the approved numeric peer on the selected network. Android retains control of network policy. */
internal object CameraReachability {
    private const val TEST_TIMEOUT_MS = 2000

    @JvmStatic
    fun network(
        context: Context,
        camera: CameraProfile?,
    ): Network? {
        val peer = camera?.host()?.let(ConnectLan::parsePrivateV4) ?: return null
        return try {
            CameraLan.endpoint(context, peer, camera.id).network
        } catch (_: DiscoveryFailure) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun socket(
        context: Context,
        expected: Network,
        peer: InetAddress?,
        cameraId: String? = null,
    ): Socket {
        if (peer == null) throw IOException("Missing camera address")
        val lan = CameraLan.endpoint(context, peer, cameraId)
        if (lan.network != expected) throw IOException("LAN changed")
        return open(lan, { expected.socketFactory.createSocket() }, { Socket(Proxy.NO_PROXY) })
    }

    fun interface Opener {
        @Throws(IOException::class)
        fun open(): Socket
    }

    @JvmStatic
    @Throws(IOException::class)
    fun open(
        lan: CameraLan,
        physical: Opener,
        system: Opener,
    ): Socket {
        // An unbound UDP lookup cannot predict a TCP connection bound to the Wi-Fi address.
        if (lan.remote || lan.requireBinding) return bindSource(physical.open(), lan.local.ip)
        if (!lan.systemOnly) {
            try {
                return bindSource(physical.open(), lan.local.ip)
            } catch (failure: IOException) {
                if (!lan.vpnActive) throw failure
            } catch (failure: SecurityException) {
                if (!lan.vpnActive) throw failure
            }
        }
        return bindSource(system.open(), lan.local.ip)
    }

    private fun bindSource(
        socket: Socket,
        local: InetAddress,
    ) = socket.keepOnSuccess {
        bind(InetSocketAddress(local, 0))
    }

    @JvmStatic
    @Throws(IOException::class)
    @Suppress("LongParameterList") // Preserve the existing transport API, including its endpoint checks.
    @JvmOverloads
    fun connect(
        context: Context,
        expected: Network,
        socket: Socket,
        peer: InetAddress,
        port: Int,
        timeout: Int,
        cameraId: String? = null,
    ) {
        if (cameraId != null && CameraLan.endpoint(context, peer, cameraId).network != expected) {
            throw DiscoveryFailure(R.string.discovery_changed)
        }
        socket.connect(InetSocketAddress(peer, port), timeout)
        val lan = CameraLan.endpoint(context, peer, cameraId)
        val sameRoute = lan.network == expected && lan.local.ip == socket.localAddress
        if (!sameRoute ||
            peer != socket.inetAddress ||
            socket.port != port
        ) {
            throw DiscoveryFailure(R.string.discovery_changed)
        }
    }

    @JvmStatic
    fun test(
        context: Context,
        camera: CameraProfile?,
    ): Boolean {
        if (camera == null) return false
        val expected = network(context, camera) ?: return false
        val peer = ConnectLan.parsePrivateV4(camera.host()) ?: return false
        return try {
            socket(context, expected, peer, camera.id).use {
                connect(context, expected, it, peer, camera.port(), TEST_TIMEOUT_MS, camera.id)
                expected == network(context, camera)
            }
        } catch (_: IOException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }
}

internal inline fun Socket.keepOnSuccess(operation: Socket.() -> Unit): Socket {
    var success = false
    try {
        operation()
        success = true
        return this
    } finally {
        if (!success) {
            try {
                close()
            } catch (_: IOException) {
                // Preserve the original connect/bind failure.
            }
        }
    }
}
