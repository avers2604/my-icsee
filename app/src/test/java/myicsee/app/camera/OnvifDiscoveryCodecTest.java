package myicsee.app.camera;
import org.junit.Test;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.Assert.*;
public class OnvifDiscoveryCodecTest {
    private final String id="urn:uuid:12345678-1234-1234-1234-123456789abc";
    private String response(String relates,String endpoint){
        return "<s:Envelope xmlns:s=\""+OnvifDiscoveryCodec.SOAP+"\" xmlns:a=\""+OnvifDiscoveryCodec.ADDR+
            "\" xmlns:d=\""+OnvifDiscoveryCodec.DISC+"\"><s:Header><a:RelatesTo>"+relates+"</a:RelatesTo><a:Action>"+
            OnvifDiscoveryCodec.DISC+"/ProbeMatches</a:Action></s:Header><s:Body><d:ProbeMatches><d:ProbeMatch><d:XAddrs>"+
            endpoint+"</d:XAddrs></d:ProbeMatch></d:ProbeMatches></s:Body></s:Envelope>";
    }
    private List<String> parse(String xml)throws Exception{
        byte[] bytes=xml.getBytes(StandardCharsets.UTF_8);
        return OnvifDiscoveryCodec.parse(bytes,bytes.length,id,InetAddress.getByName("192.168.1.9"));
    }
    @Test public void correlatesResponseAndBindsEndpointToSender()throws Exception{
        String good="http://192.168.1.9:8080/onvif/device_service";
        assertEquals(Collections.singletonList(good),parse(response(id,good+" http://192.168.1.10/onvif "+good)));
        assertTrue(parse(response("wrong",good)).isEmpty());
        assertTrue(parse(response(id,"http://camera.local/onvif")).isEmpty());
        assertTrue(parse(response(id,"http://user:pass@192.168.1.9/onvif")).isEmpty());
        assertTrue(parse(response(id,"http://192.168.1.9:99999/onvif")).isEmpty());
        assertTrue(parse(response(id,"http://192.168.1.9/onvif?q=1")).isEmpty());
        assertTrue(parse(response(id,"rtsp://192.168.1.9/onvif")).isEmpty());
    }
    @Test public void rejectsWrongNamespaceAndXmlDeclarations()throws Exception{
        String good=response(id,"http://192.168.1.9/onvif");
        assertTrue(parse(good.replace(OnvifDiscoveryCodec.DISC,"urn:fake")).isEmpty());
        assertTrue(parse("<!DOCTYPE s:Envelope [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"+good).isEmpty());
        assertTrue(parse(good.replace("</a:RelatesTo>","</a:RelatesTo><a:RelatesTo>"+id+"</a:RelatesTo>")).isEmpty());
        assertTrue(parse(good.replace("</d:XAddrs>","<d:Nested/></d:XAddrs>")).isEmpty());
        assertTrue(parse(good+"x".repeat(17000)).isEmpty());
    }
    @Test public void buildsTypedProbe(){
        String xml=new String(OnvifDiscoveryCodec.probe(id),StandardCharsets.UTF_8);
        assertTrue(xml.contains(id));assertTrue(xml.contains("dn:NetworkVideoTransmitter"));
        assertTrue(xml.contains(OnvifDiscoveryCodec.DISC+"/Probe"));
    }
}
