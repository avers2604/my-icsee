package myicsee.app.camera;

import android.content.Context;
import android.net.*;
import java.net.*;

/** Directly attached local LAN only; no DNS names, VPN or scan. */
final class CameraReachability {
    private CameraReachability(){}
    static Network network(Context context,CameraProfile camera){
        if(camera==null)return null;
        try{
            ConnectivityManager cm=context.getSystemService(ConnectivityManager.class);
            if(cm==null)return null;
            Network network=cm.getActiveNetwork();
            if(network==null)return null;
            NetworkCapabilities caps=cm.getNetworkCapabilities(network);
            LinkProperties props=cm.getLinkProperties(network);
            if(caps==null||props==null||caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                ||!(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)||caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)))return null;
            InetAddress peer=ConnectLan.parsePrivateV4(camera.host());
            if(peer==null)return null;
            for(LinkAddress link:props.getLinkAddresses())
                if(ConnectLan.sameSubnet(link.getAddress(),peer,link.getPrefixLength()))return network;
        }catch(Exception ignored){}
        return null;
    }
    static boolean test(Context context,CameraProfile camera){
        Network network=network(context,camera);if(network==null)return false;
        InetAddress peer=ConnectLan.parsePrivateV4(camera.host());if(peer==null)return false;
        try(Socket socket=network.getSocketFactory().createSocket()){
            socket.connect(new InetSocketAddress(peer,camera.port()),2000);
            return network.equals(network(context,camera));
        }catch(Exception unavailable){return false;}
    }
}
