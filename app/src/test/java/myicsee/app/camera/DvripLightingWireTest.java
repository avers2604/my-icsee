package myicsee.app.camera;
import org.junit.Test;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;
public class DvripLightingWireTest {
    @Test public void vendorHashKnownVectors()throws Exception{
        assertEquals("tlJwpbo6",DvripLightingWire.sofia(""));
        assertEquals("6QNMIQGe",DvripLightingWire.sofia("admin"));
        assertEquals("awAU3E4X",DvripLightingWire.sofia("secret"));
        assertEquals("iigYAvIp",DvripLightingWire.sofia("пароль"));
    }
    private byte[] response(int id,int seq,String json){
        byte[] payload=(json+"\n\u0000").getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(20+payload.length).order(ByteOrder.LITTLE_ENDIAN)
            .put((byte)255).put((byte)1).putShort((short)0).putInt(7).putInt(seq).putShort((short)0)
            .putShort((short)id).putInt(payload.length).put(payload).array();
    }
    @Test public void acceptsCorrelatedBoundedFrame()throws Exception{
        byte[] data=response(1043,2,"{\"Name\":\"Camera.ParamEx\",\"Ret\":100}");
        DvripLightingWire.Frame frame=DvripLightingWire.read(new ByteArrayInputStream(data),1043,2);
        assertEquals(7,frame.session);assertEquals(2,frame.sequence);assertTrue(frame.json.contains("Camera.ParamEx"));
        assertEquals(7,DvripLightingWire.session("0x00000007"));
        assertEquals(0xff,DvripLightingWire.encode(0,0,1000,"{}")[0]&255);
        try{DvripLightingWire.encode(7,1,1040,"{}");fail();}catch(IOException expected){}
        try{DvripLightingWire.read(new ByteArrayInputStream(data),1043,1);fail();}catch(IOException expected){}
        ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).putInt(16,1000000);
        try{DvripLightingWire.read(new ByteArrayInputStream(data),1043,2);fail();}catch(IOException expected){}
    }
    @Test public void rejectsDeepAndMalformedJson()throws Exception{
        DvripLightingWire.validateJsonBounds("{\"text\":\"escaped \\\" and }\",\"array\":[1,2]}");
        for(String bad:new String[]{"{}{}","{\"x\":[}","{\"x\":/*comment*/1}","{\"x\":"+"[".repeat(30)+"]".repeat(30)+"}"}){
            try{DvripLightingWire.validateJsonBounds(bad);fail(bad);}catch(IOException expected){}
        }
    }
}
