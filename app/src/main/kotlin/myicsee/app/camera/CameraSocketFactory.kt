package myicsee.app.camera

import android.content.Context
import android.net.Network
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import javax.net.SocketFactory

/** Only create connected RTSP sockets for the approved numeric endpoint on the selected LAN. */
internal class CameraSocketFactory(
    context: Context,
    private val network: Network,
    private val camera: CameraProfile,
) : SocketFactory() {
    private val context = context.applicationContext

    @Throws(IOException::class)
    override fun createSocket(): Socket = throw IOException("Unbound RTSP socket denied")

    @Throws(IOException::class)
    override fun createSocket(
        host: String?,
        port: Int,
    ): Socket {
        if (!CameraStreamPolicy.allows(camera, host, port) || network != CameraReachability.network(context, camera)) {
            throw IOException("RTSP destination unavailable")
        }
        val peer = ConnectLan.parsePrivateV4(camera.host()) ?: throw IOException("Invalid RTSP address")
        return CameraReachability.socket(context, network, peer, camera.id).keepOnSuccess {
            CameraReachability.connect(context, network, this, peer, port, CONNECT_TIMEOUT_MS, camera.id)
            if (network != CameraReachability.network(context, camera)) throw IOException("Network changed")
        }
    }

    @Throws(IOException::class)
    override fun createSocket(
        host: InetAddress?,
        port: Int,
    ): Socket = createSocket(host?.hostAddress, port)

    @Throws(IOException::class)
    override fun createSocket(
        host: String?,
        port: Int,
        local: InetAddress?,
        localPort: Int,
    ): Socket = throw IOException("Explicit local bind unsupported")

    @Throws(IOException::class)
    override fun createSocket(
        host: InetAddress?,
        port: Int,
        local: InetAddress?,
        localPort: Int,
    ): Socket = throw IOException("Explicit local bind unsupported")

    private companion object {
        const val CONNECT_TIMEOUT_MS = 3000
    }
}
