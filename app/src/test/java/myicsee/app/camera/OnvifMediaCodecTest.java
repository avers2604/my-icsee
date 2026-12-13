package myicsee.app.camera;
import org.junit.Test;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.Assert.*;
public class OnvifMediaCodecTest {
    private byte[] soap(String body){
        return ("<s:Envelope xmlns:s=\""+OnvifMediaCodec.SOAP+"\" xmlns:tds=\""+OnvifMediaCodec.DEVICE+
            "\" xmlns:trt=\""+OnvifMediaCodec.MEDIA+"\" xmlns:tt=\""+OnvifMediaCodec.TT+"\"><s:Body>"+body+"</s:Body></s:Envelope>").getBytes(StandardCharsets.UTF_8);
    }
    @Test public void choosesSmallerH264First()throws Exception{
        String large="<trt:Profiles token=\"large\"><tt:Name>Main</tt:Name><tt:VideoEncoderConfiguration><tt:Encoding>H264</tt:Encoding><tt:Resolution><tt:Width>1920</tt:Width><tt:Height>1080</tt:Height></tt:Resolution></tt:VideoEncoderConfiguration></trt:Profiles>";
        String small=large.replace("large","small").replace("Main","Sub").replace("1920","640").replace("1080","360");
        List<OnvifMediaCodec.Profile> profiles=OnvifMediaCodec.profiles(soap("<trt:GetProfilesResponse>"+large+small+"</trt:GetProfilesResponse>"));
        assertEquals(2,profiles.size());assertEquals("small",profiles.get(0).token);assertEquals(640,profiles.get(0).width);
    }
    @Test public void verifiesEndpointAndEscapesToken()throws Exception{
        byte[] response=soap("<trt:GetStreamUriResponse><trt:MediaUri><tt:Uri>rtsp://192.168.1.9/sub</tt:Uri></trt:MediaUri></trt:GetStreamUriResponse>");
        assertEquals("rtsp://192.168.1.9/sub",OnvifMediaCodec.stream(response,"192.168.1.9"));
        try{OnvifMediaCodec.stream(response,"192.168.1.10");fail();}catch(IOException expected){}
        String request=new String(OnvifMediaCodec.request(OnvifMediaCodec.Operation.STREAM,"a&lt;&b","viewer","secret"),StandardCharsets.UTF_8);
        assertTrue(request.contains("a&amp;lt;&amp;b"));assertTrue(request.contains("PasswordDigest"));assertFalse(request.contains(">secret<"));
        assertTrue(request.contains("RTP-Unicast"));
    }
    @Test public void httpBoundsAndNoRedirect()throws Exception{
        byte[] good="HTTP/1.1 200 OK\r\nContent-Length: 3\r\n\r\nabc".getBytes(StandardCharsets.US_ASCII);
        assertArrayEquals("abc".getBytes(StandardCharsets.US_ASCII),OnvifHttpResponse.read(new ByteArrayInputStream(good)));
        byte[] chunked="HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabc\r\n0\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
        assertArrayEquals("abc".getBytes(StandardCharsets.US_ASCII),OnvifHttpResponse.read(new ByteArrayInputStream(chunked)));
        for(String bad:new String[]{"HTTP/1.1 302 Found\r\n\r\n","HTTP/1.1 200 OK\r\nContent-Length: 99999\r\n\r\n","HTTP/1.1 200 OK\r\nContent-Length: 1\r\nTransfer-Encoding: chunked\r\n\r\n"}){
            try{OnvifHttpResponse.read(new ByteArrayInputStream(bad.getBytes(StandardCharsets.US_ASCII)));fail();}catch(IOException expected){}
        }
    }
    @Test public void mediaAddressMustBeSameCamera()throws Exception{
        byte[] response=soap("<tds:GetCapabilitiesResponse><tds:Capabilities><tt:Media><tt:XAddr>http://192.168.1.9/onvif/media</tt:XAddr></tt:Media></tds:Capabilities></tds:GetCapabilitiesResponse>");
        assertEquals("http://192.168.1.9/onvif/media",OnvifMediaCodec.mediaEndpoint(response,"192.168.1.9"));
        try{OnvifMediaCodec.mediaEndpoint(response,"192.168.1.10");fail();}catch(IOException expected){}
    }
}
