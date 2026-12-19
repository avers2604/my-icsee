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

    @Test public void typedDeviceProbeAndIndependentCorrelation() throws Exception {
        String second = OnvifDiscoveryCodec.messageId();
        String request = new String(OnvifDiscoveryCodec.deviceProbe(second), StandardCharsets.UTF_8);
        assertTrue(request.contains("xmlns:tds=\"http://www.onvif.org/ver10/device/wsdl\""));
        assertTrue(request.contains("<d:Types>tds:Device</d:Types>"));
        assertTrue(request.contains(second));
        assertFalse(request.contains("NetworkVideoTransmitter"));
        String endpoint = "http://192.168.1.9:8899/onvif/device_service";
        byte[] xml = response(second, endpoint).getBytes(StandardCharsets.UTF_8);
        Set<String> sent = new HashSet<>(Collections.singleton(id));
        InetAddress sender = InetAddress.getByName("192.168.1.9");
        assertTrue(OnvifDiscoveryCodec.parseReplies(xml, xml.length, sent, sender).isEmpty());
        sent.add(second);
        assertEquals(Collections.singletonList(endpoint),
                OnvifDiscoveryCodec.parseReplies(xml, xml.length, sent, sender));
        assertTrue(OnvifDiscoveryCodec.parseReplies(xml, xml.length, sent,
                InetAddress.getByName("192.168.1.10")).isEmpty());
    }

    @Test public void acceptsConsistentAddressingAndBoundedEncodingVariants() throws Exception {
        String endpoint = "http://192.168.1.9:8899/onvif/device_service";
        String xml = response(id, endpoint).replace(OnvifDiscoveryCodec.ADDR, OnvifDiscoveryCodec.ADDR_2005);
        assertEquals(Collections.singletonList(endpoint), parse("\uFEFF" + xml + "\0"));
        assertTrue(parse(xml + "\0\0").isEmpty());
        assertTrue(parse(xml.replace("8899", "88\099")).isEmpty());
        assertTrue(parse(xml.replace("<a:Action>", "<a:Action xmlns:a=\"" +
                OnvifDiscoveryCodec.ADDR + "\">")).isEmpty());
        assertTrue(parse(xml.replace(id, OnvifDiscoveryCodec.messageId())).isEmpty());
        assertTrue(parse(xml.replace("/ProbeMatches</a:Action>", "/Hello</a:Action>")).isEmpty());
    }
}
