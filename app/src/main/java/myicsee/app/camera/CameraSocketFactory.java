package myicsee.app.camera;

import android.content.Context;
import android.net.Network;
import java.net.*;
import java.io.IOException;
import javax.net.SocketFactory;

/** RTSP uses only a connected socket to the approved numeric endpoint, on the selected LAN. */
final class CameraSocketFactory extends SocketFactory {
    private final Context context;
    private final Network network;
    private final CameraProfile camera;
    CameraSocketFactory(Context context,Network network,CameraProfile camera){
        this.context=context.getApplicationContext();this.network=network;this.camera=camera;
    }
    @Override public Socket createSocket()throws IOException{throw new IOException("Unbound RTSP socket denied");}
    @Override public Socket createSocket(String host,int port)throws IOException{
        if(!CameraStreamPolicy.allows(camera,host,port)||!network.equals(CameraReachability.network(context,camera)))
            throw new IOException("RTSP destination unavailable");
        InetAddress peer=ConnectLan.parsePrivateV4(camera.host());
        if(peer==null)throw new IOException("Invalid RTSP address");
        Socket socket=CameraReachability.socket(context,network,peer);
        try{
            CameraReachability.connect(context,network,socket,peer,port,3000);
            if(!network.equals(CameraReachability.network(context,camera)))throw new IOException("Network changed");
            return socket;
        }catch(IOException|RuntimeException failure){try{socket.close();}catch(IOException ignored){}throw failure;}
    }
    @Override public Socket createSocket(InetAddress host,int port)throws IOException{
        return createSocket(host==null?null:host.getHostAddress(),port);
    }
    @Override public Socket createSocket(String host,int port,InetAddress local,int localPort)throws IOException{
        throw new IOException("Explicit local bind unsupported");
    }
    @Override public Socket createSocket(InetAddress host,int port,InetAddress local,int localPort)throws IOException{
        throw new IOException("Explicit local bind unsupported");
    }
}
