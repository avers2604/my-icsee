package myicsee.app.camera;

import java.net.URI;
import java.net.InetAddress;
import java.util.UUID;
import myicsee.core.LensPair;

/** Manual, numeric private-LAN RTSP endpoint; user info is stored separately. */
final class CameraProfile {
    static final int LIMIT=8;
    final String id,name,endpoint,user,password,deviceService,profileToken;
    final String firstSource,secondSource,secondEndpoint,secondToken;
    private CameraProfile(String id,String name,String endpoint,String user,String password,String deviceService,String profileToken){
        this(id,name,endpoint,user,password,deviceService,profileToken,"","","","");
    }
    private CameraProfile(String id,String name,String endpoint,String user,String password,String deviceService,String profileToken,String firstSource,String secondSource,String secondEndpoint,String secondToken){
        this.id=id;this.name=name;this.endpoint=endpoint;this.user=user;this.password=password;
        this.firstSource=firstSource;this.secondSource=secondSource;this.secondEndpoint=secondEndpoint;this.secondToken=secondToken;
        this.deviceService=deviceService;this.profileToken=profileToken;
    }
    boolean hasOnvif(){return !deviceService.isEmpty()&&!profileToken.isEmpty();}
    CameraProfile withOnvif(String device,String token){
        try{
            if(!OnvifMediaCodec.token(token)||OnvifDiscoveryCodec.endpoint(device,InetAddress.getByName(host()))==null)return null;
            return new CameraProfile(id,name,endpoint,user,password,device,token);
        }catch(Exception invalid){return null;}
    }
    boolean hasSecondLens(){return !secondEndpoint.isEmpty();}
    CameraProfile withSecondLens(String firstSource,String secondSource,String secondEndpoint,String secondToken){
        if(!hasOnvif()||!LensPair.eligible(profileToken,firstSource,secondToken,secondSource)||!text(secondEndpoint,512)||!validEndpoint(secondEndpoint)||endpoint.equals(secondEndpoint))return null;
        if(!host().equals(URI.create(secondEndpoint).getHost()))return null;
        return new CameraProfile(id,name,endpoint,user,password,deviceService,profileToken,firstSource,secondSource,secondEndpoint,secondToken);
    }
    CameraProfile secondLens(){
        if(!hasSecondLens())return null;
        return new CameraProfile(id,name,secondEndpoint,user,password,deviceService,secondToken);
    }
    static boolean idValid(String id){
        return id!=null&&id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    }
    static String newId(){return UUID.randomUUID().toString();}
    private static boolean text(String s,int max){
        return s!=null&&s.length()<=max&&!s.matches("(?s).*[\\p{C}\\p{Zl}\\p{Zp}].*");
    }
    static CameraProfile of(String id,String name,String endpoint,String user,String password){
        if(!idValid(id)||!text(name,40)||name.trim().isEmpty()||!text(endpoint,512)
            ||!text(user,128)||!text(password,128)||!validEndpoint(endpoint))return null;
        return new CameraProfile(id,name.trim(),endpoint,user,password,"","");
    }
    static boolean validEndpoint(String raw){
        try{
            URI uri=new URI(raw);
            if(!"rtsp".equals(uri.getScheme())||uri.getRawUserInfo()!=null||uri.getRawFragment()!=null)return false;
            String host=uri.getHost();
            if(host==null||!host.matches("(0|[1-9][0-9]{0,2})(\\.(0|[1-9][0-9]{0,2})){3}"))return false;
            byte[] address=new byte[4];String[] parts=host.split("\\.");
            for(int i=0;i<4;i++){int b=Integer.parseInt(parts[i]);if(b>255)return false;address[i]=(byte)b;}
            if(!ConnectLan.privateV4(InetAddress.getByAddress(address)))return false;
            int port=uri.getPort();
            if(port!=-1&&(port<1||port>65535))return false;
            if(!uri.getRawAuthority().equals(host+(port==-1?"":":"+port)))return false;
            return uri.getRawPath()!=null&&!uri.getRawPath().isEmpty();
        }catch(Exception invalid){return false;}
    }
    int port(){int port=URI.create(endpoint).getPort();return port<0?554:port;}
    String host(){return URI.create(endpoint).getHost();}
}
