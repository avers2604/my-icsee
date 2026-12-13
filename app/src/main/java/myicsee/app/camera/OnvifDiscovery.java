package myicsee.app.camera;

import android.content.Context;
import android.net.*;
import android.os.SystemClock;
import java.net.*;
import java.util.*;

/** One foreground, user-started, bounded multicast probe. No scanning or credentials. */
final class OnvifDiscovery implements AutoCloseable {
    static final int MAX_RESULTS=16;
    static final class Result {
        final String host,deviceService;
        Result(String host,String deviceService){this.host=host;this.deviceService=deviceService;}
    }
    private volatile boolean closed;
    private DatagramSocket socket;
    private synchronized boolean own(DatagramSocket next){
        if(closed){next.close();return false;}socket=next;return true;
    }
    List<Result> search(Context context)throws Exception{
        if(closed)return Collections.emptyList();
        ConnectivityManager cm=context.getSystemService(ConnectivityManager.class);
        if(cm==null)throw new java.io.IOException("No LAN");
        Network network=cm.getActiveNetwork();
        if(network==null)throw new java.io.IOException("No LAN");
        NetworkCapabilities caps=cm.getNetworkCapabilities(network);
        LinkProperties properties=cm.getLinkProperties(network);
        if(caps==null||properties==null||caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            ||!(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)||caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)))
            throw new java.io.IOException("No direct LAN");
        LinkAddress local=null;
        for(LinkAddress link:properties.getLinkAddresses())
            if(ConnectLan.privateV4(link.getAddress())&&link.getPrefixLength()>=8&&link.getPrefixLength()<=30){local=link;break;}
        if(local==null)throw new java.io.IOException("No private IPv4");
        Map<String,Result> results=new LinkedHashMap<>();
        String id=OnvifDiscoveryCodec.messageId();byte[] request=OnvifDiscoveryCodec.probe(id);
        try(DatagramSocket udp=new DatagramSocket(null)){
            if(!own(udp))return Collections.emptyList();
            network.bindSocket(udp);udp.bind(new InetSocketAddress(local.getAddress(),0));
            udp.setSoTimeout(350);
            InetAddress multicast=InetAddress.getByAddress(new byte[]{(byte)239,(byte)255,(byte)255,(byte)250});
            DatagramPacket query=new DatagramPacket(request,request.length,multicast,3702);
            long start=SystemClock.elapsedRealtime(),end=start+6000;boolean repeated=false;int packets=0;
            udp.send(query);
            byte[] buffer=new byte[OnvifDiscoveryCodec.MAX_PACKET+1];
            while(!closed&&SystemClock.elapsedRealtime()<end&&packets<64&&results.size()<MAX_RESULTS){
                if(!network.equals(cm.getActiveNetwork())||!localStillPresent(cm,network,local))throw new java.io.IOException("LAN changed");
                if(!repeated&&SystemClock.elapsedRealtime()-start>=800){udp.send(query);repeated=true;}
                DatagramPacket response=new DatagramPacket(buffer,buffer.length);
                try{udp.receive(response);}catch(SocketTimeoutException wait){continue;}
                packets++;
                InetAddress sender=response.getAddress();
                if(!ConnectLan.sameSubnet(local.getAddress(),sender,local.getPrefixLength()))continue;
                for(String endpoint:OnvifDiscoveryCodec.parse(buffer,response.getLength(),id,sender)){
                    String host=sender.getHostAddress();
                    if(!results.containsKey(host)&&results.size()<MAX_RESULTS)results.put(host,new Result(host,endpoint));
                }
            }
        }finally{synchronized(this){socket=null;}}
        return closed?Collections.emptyList():new ArrayList<>(results.values());
    }
    private static boolean localStillPresent(ConnectivityManager cm,Network network,LinkAddress local){
        LinkProperties properties=cm.getLinkProperties(network);
        NetworkCapabilities caps=cm.getNetworkCapabilities(network);
        return properties!=null&&caps!=null&&!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)&&properties.getLinkAddresses().contains(local);
    }
    @Override public synchronized void close(){closed=true;if(socket!=null){socket.close();socket=null;}}
}
