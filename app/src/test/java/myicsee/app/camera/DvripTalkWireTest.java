package myicsee.app.camera;
import org.junit.Test;
import java.nio.*;
import org.json.*;
import static org.junit.Assert.*;
public class DvripTalkWireTest {
    @Test public void packetHeaderAndSilence()throws Exception{
        byte[] frame=DvripTalkWire.audio(1,0,new short[320]);
        ByteBuffer b=ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(1432,b.getShort(14)&65535);assertEquals(3,b.getInt(8));assertEquals(328,b.getInt(16));
        assertEquals(348,frame.length);assertEquals(0xd5,frame[28]&255);
    }
    @Test public void boundedDuration()throws Exception{
        try{DvripTalkWire.audio(1,200,new short[320]);fail();}catch(java.io.IOException expected){}
        try{DvripTalkWire.audio(1,0,new short[319]);fail();}catch(java.io.IOException expected){}
    }
    @Test public void claimAndStart()throws Exception{
        for(boolean claim:new boolean[]{true,false}){
            byte[] frame=DvripTalkWire.control(1,claim);
            ByteBuffer b=ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(claim?1434:1430,b.getShort(14)&65535);
            JSONObject j=new JSONObject(new String(frame,20,frame.length-22,java.nio.charset.StandardCharsets.UTF_8));
            assertEquals(claim?"Claim":"Start",j.getJSONObject("OPTalk").getString("Action"));
        }
    }
}
