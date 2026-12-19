package myicsee.app.camera;

import android.content.Context;
import android.net.*;
import java.net.*;
import java.io.IOException;

/** Only the approved, directly attached numeric peer. Android retains control of network policy. */
final class CameraReachability {
    private CameraReachability(){}
    static Network network(Context context,CameraProfile camera){
        if(camera==null)return null;
        try{
            InetAddress peer=ConnectLan.parsePrivateV4(camera.host());
            return peer==null?null:CameraLan.available(context,peer).network;
        }catch(Exception ignored){return null;}
    }
    static Socket socket(Context context, Network expected, InetAddress peer) throws IOException {
        if (peer == null) throw new IOException("Missing camera address");
        CameraLan lan = CameraLan.available(context, peer);
        if (!lan.network.equals(expected)) throw new IOException("LAN changed");
        return open(lan, () -> expected.getSocketFactory().createSocket(), () -> new Socket(java.net.Proxy.NO_PROXY));
    }

    interface Opener { Socket open() throws IOException; }

    static Socket open(CameraLan lan, Opener physical, Opener system) throws IOException {
        // An unbound UDP route lookup cannot predict a TCP connection bound to the Wi-Fi address.
        // On VPNs that hide the Network or deny explicit binding, use Android's normal socket policy.
        if (!lan.systemOnly) {
            try {
                return bindSource(physical.open(), lan.local.ip);
            } catch (IOException | SecurityException unavailable) {
                if (!lan.vpnActive) throw unavailable;
            }
        }
        return bindSource(system.open(), lan.local.ip);
    }

    private static Socket bindSource(Socket socket, InetAddress local) throws IOException {
        try {
            socket.bind(new InetSocketAddress(local, 0));
            return socket;
        } catch (IOException | RuntimeException error) {
            try { socket.close(); } catch (IOException ignored) {}
            throw error;
        }
    }

    static void connect(Context context, Network expected, Socket socket, InetAddress peer, int port, int timeout)
            throws IOException {
        socket.connect(new InetSocketAddress(peer, port), timeout);
        CameraLan lan = CameraLan.available(context, peer);
        if (!lan.network.equals(expected) || !lan.local.ip.equals(socket.getLocalAddress())
                || !peer.equals(socket.getInetAddress()) || socket.getPort() != port)
            throw new DiscoveryFailure(myicsee.app.R.string.discovery_changed);
    }

    static boolean test(Context context,CameraProfile camera){
        Network network=network(context,camera);if(network==null)return false;
        InetAddress peer=ConnectLan.parsePrivateV4(camera.host());if(peer==null)return false;
        try(Socket socket=socket(context,network,peer)){
            connect(context,network,socket,peer,camera.port(),2000);
            return network.equals(network(context,camera));
        }catch(Exception unavailable){return false;}
    }
}
