package myicsee.app.camera;

import java.net.*;
import java.nio.charset.StandardCharsets;

/** Keep RTSP credentials out of UI and restrict socket destinations to the configured endpoint. */
final class CameraStreamPolicy {
    private CameraStreamPolicy(){}
    static boolean allows(CameraProfile p,String host,int port){
        return p!=null&&p.host().equals(host)&&p.port()==port;
    }
    static String playbackUri(CameraProfile p){
        if(p==null||p.user.contains(":")||(p.user.isEmpty()&&!p.password.isEmpty()))return null;
        if(p.user.isEmpty())return p.endpoint;
        return "rtsp://"+encode(p.user)+":"+encode(p.password)+"@"+p.endpoint.substring(7);
    }
    private static String encode(String value){
        StringBuilder out=new StringBuilder();
        final String hex="0123456789ABCDEF";
        for(byte b:value.getBytes(StandardCharsets.UTF_8)){
            int n=b&255;
            if((n>=65&&n<=90)||(n>=97&&n<=122)||(n>=48&&n<=57)||n==45||n==46||n==95||n==126)out.append((char)n);
            else out.append('%').append(hex.charAt(n>>>4)).append(hex.charAt(n&15));
        }
        return out.toString();
    }
}
