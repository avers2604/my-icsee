package myicsee.app.camera;

import myicsee.app.R;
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
    private boolean defaultVelocity;
    private volatile PtzPulse pulse;
    private volatile boolean pulseCancelled;
    interface Tcp { Socket open(Context context, Network expected, InetAddress peer) throws IOException; }
    private final Tcp tcp;
    private final long lanHandle;
    private List<OnvifMediaCodec.Preset> presets=Collections.emptyList();
    OnvifMediaClient(Context context,OnvifDiscovery.Result selected,String user,String password)throws Exception{
        this(context,selected,user,password,null);
    }
    OnvifMediaClient(Context context,OnvifDiscovery.Result selected,String user,String password,Network expectedNetwork)throws Exception{
        this(context,selected,user,password,expectedNetwork,CameraReachability::socket);
    }
    OnvifMediaClient(Context context,OnvifDiscovery.Result selected,String user,String password,Network expectedNetwork,Tcp tcp)throws Exception{
        this.tcp=tcp;
        this.context=context.getApplicationContext();host=selected.host;device=selected.deviceService;this.user=user;this.password=password;
        peer=ConnectLan.parsePrivateV4(host);
        if(!OnvifMediaCodec.credential(user)||!OnvifMediaCodec.credential(password)||(user.isEmpty()&&!password.isEmpty())
            ||OnvifDiscoveryCodec.endpoint(device,peer)==null)throw new IOException("Invalid camera");
        CameraLan lan=CameraLan.available(context,peer);
        network=lan.network;
        lanHandle=lan.handle();
        if(expectedNetwork!=null&&!expectedNetwork.equals(network))throw new DiscoveryFailure(R.string.discovery_changed);
    }
    private void checkLan()throws IOException{
        if(closed||CameraLan.available(context,peer).handle()!=lanHandle)throw new DiscoveryFailure(R.string.discovery_changed);
    }
    private synchronized void own(Socket next)throws IOException{
        if(closed){next.close();throw new IOException("Closed");}socket=next;
    }
    private synchronized void discard(Socket old){
        try{old.close();}catch(IOException ignored){}
        if(socket==old)socket=null;
    }
    private String service(boolean motor)throws Exception{
        try{
            String endpoint;
            try{
                byte[] caps=call(device,motor?OnvifMediaCodec.Operation.PTZ_CAPABILITIES:OnvifMediaCodec.Operation.CAPABILITIES,null);
                endpoint=motor?OnvifMediaCodec.ptzEndpoint(caps,host):OnvifMediaCodec.mediaEndpoint(caps,host);
            }catch(OnvifFailure.Unsupported missing){
                // Only a missing operation or an absent service can trigger a read-only alternative.
                endpoint=OnvifMediaCodec.serviceEndpoint(call(device,OnvifMediaCodec.Operation.SERVICES,null),
                    host,motor?OnvifMediaCodec.PTZ:OnvifMediaCodec.MEDIA);
            }
            if("https".equals(URI.create(device).getScheme())&&!"https".equals(URI.create(endpoint).getScheme()))
                throw new OnvifFailure(R.string.onvif_tls);
            return endpoint;
        }catch(Exception failure){
            throw OnvifFailure.describe(failure,motor?R.string.ptz_service_error:R.string.onvif_media);
        }
    }
    List<OnvifMediaCodec.Profile> profiles()throws Exception{
        media=service(false);
        try{
            return OnvifMediaCodec.profiles(call(media,OnvifMediaCodec.Operation.PROFILES,null));
        }catch(Exception failure){throw OnvifFailure.describe(failure,R.string.onvif_profiles);}
    }
    String stream(OnvifMediaCodec.Profile profile)throws Exception{
        if(media==null||profile==null)throw new IOException("No profile");
        try{
            return OnvifMediaCodec.stream(call(media,OnvifMediaCodec.Operation.STREAM,profile.token),host);
        }catch(Exception failure){throw OnvifFailure.describe(failure,R.string.onvif_stream);}
    }
    byte[] snapshotJpeg(String token)throws Exception{
        if(!OnvifMediaCodec.token(token))throw new IOException("Invalid profile");
        media=service(false);
        String endpoint=OnvifMediaCodec.snapshot(call(media,OnvifMediaCodec.Operation.SNAPSHOT,token),media);
        checkLan();
        URI uri=URI.create(endpoint);boolean tls="https".equals(uri.getScheme());int port=uri.getPort()==-1?(tls?443:80):uri.getPort();
        Socket raw;
        try{raw=tcp.open(context,network,peer);own(raw);}
        catch(Exception failure){throw OnvifFailure.describe(failure,R.string.onvif_connect);}
        Runnable timeout=()->discard(raw);main.postDelayed(timeout,7000);
        try{
            try{CameraReachability.connect(context,network,raw,peer,port,3000);raw.setSoTimeout(4500);}
            catch(Exception failure){throw OnvifFailure.describe(failure,R.string.onvif_connect);}
            Socket connection=raw;
            if(tls){
                SSLSocketFactory factory=(SSLSocketFactory)SSLSocketFactory.getDefault();
                SSLSocket secure=(SSLSocket)factory.createSocket(raw,host,port,true);
                SSLParameters params=secure.getSSLParameters();params.setEndpointIdentificationAlgorithm("HTTPS");secure.setSSLParameters(params);
                secure.startHandshake();connection=secure;
            }
            checkLan();
            String path=uri.getRawPath()+(uri.getRawQuery()==null?"":"?"+uri.getRawQuery());
            OutputStream out=connection.getOutputStream();
            out.write(("GET "+path+" HTTP/1.1\r\nHost: "+host+":"+port+"\r\nAccept: image/jpeg\r\nConnection: close\r\nAccept-Encoding: identity\r\n\r\n").getBytes(StandardCharsets.US_ASCII));out.flush();
            byte[] data=OnvifHttpResponse.jpeg(connection.getInputStream());
            checkLan();
            if(!myicsee.core.SnapshotPolicy.jpeg(data))throw new IOException("JPEG rejected");
            return data;
        }finally{main.removeCallbacks(timeout);discard(raw);}
    }
    void preparePtz(String token)throws Exception{
        if(!OnvifMediaCodec.token(token))throw new IOException("Invalid profile");
        OnvifMediaCodec.Profile selected=OnvifMediaCodec.controlProfile(profiles(),token);
        if(selected==null)throw new OnvifFailure(R.string.ptz_missing_config);
        ptz=service(true);
        profileToken=selected.token;
        defaultVelocity=selected.defaultVelocity;
        try{
            options=call(ptz,OnvifMediaCodec.Operation.OPTIONS,selected.ptzConfig);
            OnvifMediaCodec.validateOptions(options);
        }
        catch(CameraAccessDenied|DiscoveryFailure denied){throw denied;}
        catch(OnvifFailure.Unsupported unsupported){options=null;}
        catch(Exception failure){throw OnvifFailure.describe(failure,R.string.ptz_options_error);}
        try{presets=OnvifMediaCodec.presets(call(ptz,OnvifMediaCodec.Operation.PRESETS,profileToken));}
        catch(DiscoveryFailure changed){throw changed;}
        catch(CameraAccessDenied denied){
            if(!hasMoves())throw denied;
            presets=Collections.emptyList();
        }
        catch(Exception unsupported){presets=Collections.emptyList();}
    }
    private boolean hasMoves(){
        for(OnvifMediaCodec.Step step:OnvifMediaCodec.Step.values())if(supports(step))return true;
        return false;
    }
    boolean supports(OnvifMediaCodec.Step step){
        try{
            if(step==OnvifMediaCodec.Step.PULSE)
                return options==null?defaultVelocity:OnvifMediaCodec.pulseSupported(options);
            return options!=null&&OnvifMediaCodec.relativeSupported(options,step);
        }catch(Exception invalid){return false;}
    }
    List<OnvifMediaCodec.Preset> presets(){return new ArrayList<>(presets);}
    void move(OnvifMediaCodec.Direction direction,OnvifMediaCodec.Step step)throws Exception{
        if(ptz==null||profileToken==null||!supports(step))throw new IOException("Movement unsupported");
        if(step!=OnvifMediaCodec.Step.PULSE){
            OnvifMediaCodec.acknowledged(call(ptz,OnvifMediaCodec.Operation.RELATIVE,profileToken,null,direction,step),OnvifMediaCodec.Operation.RELATIVE);
            return;
        }
        final String endpoint=ptz, token=profileToken;
        PtzPulse guard=new PtzPulse(()->{
            try(OnvifMediaClient halt=new OnvifMediaClient(context,new OnvifDiscovery.Result(host,device),user,password,network,tcp)){
                if(lanHandle!=halt.lanHandle)throw new DiscoveryFailure(R.string.discovery_changed);
                halt.ptz=endpoint;
                halt.profileToken=token;
                halt.stop();
            }
        });
        pulse=guard;
        try{
            byte[] reply=call(ptz,OnvifMediaCodec.Operation.PULSE,profileToken,null,direction,step);
            OnvifMediaCodec.acknowledged(reply,OnvifMediaCodec.Operation.PULSE);
        }catch(CameraAccessDenied denied){
            guard.denied();
            throw denied;
        }finally{
            try{guard.await();}finally{pulse=null;}
        }
    }
    void armPulse(){pulseCancelled=false;}
    void endPulse(){
        pulseCancelled=true;
        PtzPulse active=pulse;
        if(active!=null)active.cancelWait();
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
        checkLan();
        if(OnvifDiscoveryCodec.endpoint(endpoint,peer)==null)
            throw new IOException("Network or endpoint denied");
        URI uri=URI.create(endpoint);boolean tls="https".equals(uri.getScheme());int port=uri.getPort()==-1?(tls?443:80):uri.getPort();
        byte[] body=OnvifMediaCodec.request(op,token,user,password,preset,direction,step);
        Socket raw;
        try{raw=tcp.open(context,network,peer);own(raw);}
        catch(Exception failure){throw OnvifFailure.describe(failure,R.string.onvif_connect);}
        Runnable timeout=()->discard(raw);main.postDelayed(timeout,7000);
        try{
            try{CameraReachability.connect(context,network,raw,peer,port,3000);raw.setSoTimeout(4500);}
            catch(Exception failure){throw OnvifFailure.describe(failure,R.string.onvif_connect);}
            Socket connection=raw;
            if(tls){
                SSLSocketFactory factory=(SSLSocketFactory)SSLSocketFactory.getDefault();
                SSLSocket secure=(SSLSocket)factory.createSocket(raw,host,port,true);
                SSLParameters params=secure.getSSLParameters();params.setEndpointIdentificationAlgorithm("HTTPS");secure.setSSLParameters(params);
                secure.startHandshake();connection=secure;
            }
            checkLan();
            OutputStream out=connection.getOutputStream();
            String header="POST "+uri.getRawPath()+" HTTP/1.1\r\nHost: "+host+":"+port+
                "\r\nContent-Type: application/soap+xml; charset=utf-8; action=\""+OnvifMediaCodec.action(op)+
                "\"\r\nSOAPAction: \""+OnvifMediaCodec.action(op)+"\"\r\nContent-Length: "+body.length+"\r\nConnection: close\r\nAccept-Encoding: identity\r\n\r\n";
            if(op==OnvifMediaCodec.Operation.PULSE&&pulseCancelled)throw new IOException("Movement cancelled");
            out.write(header.getBytes(StandardCharsets.US_ASCII));
            try{out.write(body);out.flush();}
            finally{if(op==OnvifMediaCodec.Operation.PULSE)pulse.sent();}
            byte[] response=OnvifHttpResponse.read(connection.getInputStream());
            checkLan();
            return response;
        }finally{main.removeCallbacks(timeout);discard(raw);}
    }
    @Override public synchronized void close(){closed=true;endPulse();if(socket!=null)discard(socket);}
}
