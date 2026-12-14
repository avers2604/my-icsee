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
    @Test public void exactReadsDoNotConsumeNextFrameOrCloseStream()throws Exception{
        byte[] first=response(1043,1,"{\"Ret\":100}"),second=response(1043,2,"{\"Ret\":515}");
        ByteArrayOutputStream combined=new ByteArrayOutputStream();combined.write(first);combined.write(second);
        class Fragmented extends ByteArrayInputStream {
            boolean closed;
            Fragmented(byte[] bytes){super(bytes);}
            @Override public synchronized int read(byte[] b,int off,int len){return super.read(b,off,Math.min(len,3));}
            @Override public void close(){closed=true;}
        }
        Fragmented stream=new Fragmented(combined.toByteArray());
        assertEquals("{\"Ret\":100}",DvripLightingWire.read(stream,1043,1).json);
        assertEquals(second.length,stream.available());
        assertEquals("{\"Ret\":515}",DvripLightingWire.read(stream,1043,2).json);
        assertEquals(0,stream.available());assertFalse(stream.closed);
        for(int size=0;size<first.length;size++){
            try{DvripLightingWire.read(new ByteArrayInputStream(java.util.Arrays.copyOf(first,size)),1043,1);fail();}
            catch(EOFException expected){}
        }
    }
    @Test public void boundedReaderRejectsInvalidLengthAndZeroProgress()throws Exception{
        for(int length:new int[]{-1,32769,Integer.MAX_VALUE}){
            try{DvripPacketInput.readExact(new ByteArrayInputStream(new byte[0]),length);fail();}
            catch(IOException expected){}
        }
        InputStream stalled=new InputStream(){
            @Override public int read(){return 0;}
            @Override public int read(byte[] bytes,int off,int len){return 0;}
        };
        try{DvripPacketInput.readExact(stalled,1);fail();}catch(IOException expected){}
        assertEquals(0,DvripPacketInput.readExact(new ByteArrayInputStream(new byte[0]),0).length);
    }
}
