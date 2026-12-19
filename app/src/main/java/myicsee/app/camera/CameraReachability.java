package myicsee.app.camera;

import android.content.Context;
import android.net.*;
import java.net.*;
import java.io.IOException;

/** Directly attached local LAN only; no DNS names, VPN or scan. */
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
        // Use the ordinary system route only when Android actually picks this Wi-Fi for the camera.
        if (lan.vpnActive && WifiRoute.systemSelects(lan.local.ip, peer)) {
            Socket socket = new Socket(java.net.Proxy.NO_PROXY);
            try {
                socket.bind(new InetSocketAddress(lan.local.ip, 0));
                return socket;
            } catch (IOException | RuntimeException failure) {
                socket.close();
                throw failure;
            }
        }
        if (lan.systemOnly) throw new IOException("Local route not available");
        return expected.getSocketFactory().createSocket();
    }

    static boolean test(Context context,CameraProfile camera){
        Network network=network(context,camera);if(network==null)return false;
        InetAddress peer=ConnectLan.parsePrivateV4(camera.host());if(peer==null)return false;
        try(Socket socket=socket(context,network,peer)){
            socket.connect(new InetSocketAddress(peer,camera.port()),2000);
            return network.equals(network(context,camera));
        }catch(Exception unavailable){return false;}
    }
}
