package myicsee.app.camera;

import android.content.Context;
import android.net.*;
import android.os.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.net.ssl.*;

/** Bounded typed SOAP requests on the selected direct LAN, without HTTP redirects/proxy. */
final class OnvifMediaClient implements AutoCloseable {
    private final Context context;private final String host,device,user,password;
    private final Network network;
    private final InetAddress peer;
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile boolean closed;
    private Socket socket;
    String media;
    private String ptz,profileToken;
    private byte[] options;
    private List<OnvifMediaCodec.Preset> presets=Collections.emptyList();
    OnvifMediaClient(Context context,OnvifDiscovery.Result selected,String user,String password)throws Exception{
        this(context,selected,user,password,null);
    }
    OnvifMediaClient(Context context,OnvifDiscovery.Result selected,String user,String password,Network expectedNetwork)throws Exception{
        this.context=context.getApplicationContext();host=selected.host;device=selected.deviceService;this.user=user;this.password=password;
        peer=ConnectLan.parsePrivateV4(host);
        if(!OnvifMediaCodec.credential(user)||!OnvifMediaCodec.credential(password)||(user.isEmpty()&&!password.isEmpty())
            ||OnvifDiscoveryCodec.endpoint(device,peer)==null)throw new IOException("Invalid camera");
        network=currentNetwork();if(network==null||(expectedNetwork!=null&&!expectedNetwork.equals(network)))throw new IOException("LAN unavailable or changed");
    }
    private Network currentNetwork(){
        CameraProfile placeholder=CameraProfile.of("00000000-0000-0000-0000-000000000000","Camera","rtsp://"+host+"/","","");
        return CameraReachability.network(context,placeholder);
    }
    private synchronized void own(Socket next)throws IOException{
        if(closed){next.close();throw new IOException("Closed");}socket=next;
    }
    private synchronized void discard(Socket old){
        try{old.close();}catch(IOException ignored){}
        if(socket==old)socket=null;
    }
    List<OnvifMediaCodec.Profile> profiles()throws Exception{
        media=OnvifMediaCodec.mediaEndpoint(call(device,OnvifMediaCodec.Operation.CAPABILITIES,null),host);
        if("https".equals(URI.create(device).getScheme())&&!"https".equals(URI.create(media).getScheme()))throw new IOException("TLS downgrade denied");
        return OnvifMediaCodec.profiles(call(media,OnvifMediaCodec.Operation.PROFILES,null));
    }
    String stream(OnvifMediaCodec.Profile profile)throws Exception{
        if(media==null||profile==null)throw new IOException("No profile");
        return OnvifMediaCodec.stream(call(media,OnvifMediaCodec.Operation.STREAM,profile.token),host);
    }
    byte[] snapshotJpeg(String token)throws Exception{
        if(!OnvifMediaCodec.token(token))throw new IOException("Invalid profile");
        media=OnvifMediaCodec.mediaEndpoint(call(device,OnvifMediaCodec.Operation.CAPABILITIES,null),host);
        if("https".equals(URI.create(device).getScheme())&&!"https".equals(URI.create(media).getScheme()))throw new IOException("TLS downgrade denied");
        String endpoint=OnvifMediaCodec.snapshot(call(media,OnvifMediaCodec.Operation.SNAPSHOT,token),media);
        if(closed||!network.equals(currentNetwork()))throw new IOException("Network changed");
        URI uri=URI.create(endpoint);boolean tls="https".equals(uri.getScheme());int port=uri.getPort()==-1?(tls?443:80):uri.getPort();
        Socket raw=CameraReachability.socket(context,network,peer);own(raw);
        Runnable timeout=()->discard(raw);main.postDelayed(timeout,7000);
        try{
            raw.connect(new InetSocketAddress(peer,port),2500);raw.setSoTimeout(2500);
            Socket connection=raw;
            if(tls){
                SSLSocketFactory factory=(SSLSocketFactory)SSLSocketFactory.getDefault();
                SSLSocket secure=(SSLSocket)factory.createSocket(raw,host,port,true);
                SSLParameters params=secure.getSSLParameters();params.setEndpointIdentificationAlgorithm("HTTPS");secure.setSSLParameters(params);
                secure.startHandshake();connection=secure;
            }
            if(closed||!network.equals(currentNetwork()))throw new IOException("Network changed");
            String path=uri.getRawPath()+(uri.getRawQuery()==null?"":"?"+uri.getRawQuery());
            OutputStream out=connection.getOutputStream();
            out.write(("GET "+path+" HTTP/1.1\r\nHost: "+host+":"+port+"\r\nAccept: image/jpeg\r\nConnection: close\r\nAccept-Encoding: identity\r\n\r\n").getBytes(StandardCharsets.US_ASCII));out.flush();
            byte[] data=OnvifHttpResponse.jpeg(connection.getInputStream());
            if(closed||!network.equals(currentNetwork())||!myicsee.core.SnapshotPolicy.jpeg(data))throw new IOException("JPEG rejected");
            return data;
        }finally{main.removeCallbacks(timeout);discard(raw);}
    }
    void preparePtz(String token)throws Exception{
        if(!OnvifMediaCodec.token(token))throw new IOException("Invalid profile");
        OnvifMediaCodec.Profile selected=null;
        for(OnvifMediaCodec.Profile p:profiles())if(p.token.equals(token))selected=p;
        if(selected==null||selected.ptzConfig.isEmpty())throw new IOException("No PTZ configuration");
        ptz=OnvifMediaCodec.ptzEndpoint(call(device,OnvifMediaCodec.Operation.PTZ_CAPABILITIES,null),host);
        if("https".equals(URI.create(device).getScheme())&&!"https".equals(URI.create(ptz).getScheme()))throw new IOException("TLS downgrade denied");
        profileToken=token;
        try{options=call(ptz,OnvifMediaCodec.Operation.OPTIONS,selected.ptzConfig);}
        catch(Exception unsupported){options=null;}
        try{presets=OnvifMediaCodec.presets(call(ptz,OnvifMediaCodec.Operation.PRESETS,token));}
        catch(Exception unsupported){presets=Collections.emptyList();}
    }
    boolean supports(OnvifMediaCodec.Step step){
        try{return options!=null&&OnvifMediaCodec.relativeSupported(options,step);}catch(Exception invalid){return false;}
    }
    List<OnvifMediaCodec.Preset> presets(){return new ArrayList<>(presets);}
    void move(OnvifMediaCodec.Direction direction,OnvifMediaCodec.Step step)throws Exception{
        if(ptz==null||profileToken==null||!supports(step))throw new IOException("Movement unsupported");
        OnvifMediaCodec.acknowledged(call(ptz,OnvifMediaCodec.Operation.RELATIVE,profileToken,null,direction,step),OnvifMediaCodec.Operation.RELATIVE);
    }
    void gotoPreset(OnvifMediaCodec.Preset selected)throws Exception{
        if(ptz==null||profileToken==null||!presets.contains(selected))throw new IOException("Preset unavailable");
        OnvifMediaCodec.acknowledged(call(ptz,OnvifMediaCodec.Operation.GOTO,profileToken,selected.token,null,null),OnvifMediaCodec.Operation.GOTO);
    }
    void stop()throws Exception{
        if(ptz==null||profileToken==null)throw new IOException("PTZ unavailable");
        OnvifMediaCodec.acknowledged(call(ptz,OnvifMediaCodec.Operation.STOP,profileToken),OnvifMediaCodec.Operation.STOP);
    }
    private byte[] call(String endpoint,OnvifMediaCodec.Operation op,String token)throws Exception{
        return call(endpoint,op,token,null,null,null);
    }
    private byte[] call(String endpoint,OnvifMediaCodec.Operation op,String token,String preset,OnvifMediaCodec.Direction direction,OnvifMediaCodec.Step step)throws Exception{
        if(closed||!network.equals(currentNetwork())||OnvifDiscoveryCodec.endpoint(endpoint,peer)==null)
            throw new IOException("Network or endpoint denied");
        URI uri=URI.create(endpoint);boolean tls="https".equals(uri.getScheme());int port=uri.getPort()==-1?(tls?443:80):uri.getPort();
        byte[] body=OnvifMediaCodec.request(op,token,user,password,preset,direction,step);
        Socket raw=CameraReachability.socket(context,network,peer);own(raw);
        Runnable timeout=()->discard(raw);main.postDelayed(timeout,7000);
        try{
            raw.connect(new InetSocketAddress(peer,port),2500);raw.setSoTimeout(2500);
            Socket connection=raw;
            if(tls){
                SSLSocketFactory factory=(SSLSocketFactory)SSLSocketFactory.getDefault();
                SSLSocket secure=(SSLSocket)factory.createSocket(raw,host,port,true);
                SSLParameters params=secure.getSSLParameters();params.setEndpointIdentificationAlgorithm("HTTPS");secure.setSSLParameters(params);
                secure.startHandshake();connection=secure;
            }
            if(closed||!network.equals(currentNetwork()))throw new IOException("Network changed");
            OutputStream out=connection.getOutputStream();
            String header="POST "+uri.getRawPath()+" HTTP/1.1\r\nHost: "+host+":"+port+
                "\r\nContent-Type: application/soap+xml; charset=utf-8; action=\""+OnvifMediaCodec.action(op)+
                "\"\r\nContent-Length: "+body.length+"\r\nConnection: close\r\nAccept-Encoding: identity\r\n\r\n";
            out.write(header.getBytes(StandardCharsets.US_ASCII));out.write(body);out.flush();
            byte[] response=OnvifHttpResponse.read(connection.getInputStream());
            if(closed||!network.equals(currentNetwork()))throw new IOException("Network changed");
            return response;
        }finally{main.removeCallbacks(timeout);discard(raw);}
    }
    @Override public synchronized void close(){closed=true;if(socket!=null)discard(socket);}
}
