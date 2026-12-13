package myicsee.app.camera;

import org.junit.Test;
import org.json.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import myicsee.core.DvripCipher;
import static org.junit.Assert.*;

public class DvripCompatTransportTest {
    private byte[] frame(int sequence,int id,int version,byte[] body){
        return ByteBuffer.allocate(20+body.length).order(ByteOrder.LITTLE_ENDIAN)
            .put((byte)255).put((byte)version).putShort((short)0).putInt(1).putInt(sequence)
            .putShort((short)0).putShort((short)id).putInt(body.length).put(body).array();
    }
    private byte[] body(String json){return (json+"\n\u0000").getBytes(StandardCharsets.UTF_8);}
    @Test public void plainProbeKeepsClassicPayload()throws Exception{
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        DvripCompatTransport t=DvripCompatTransport.negotiate(new ByteArrayInputStream(frame(1,1021,0,body("{\"Ret\":100}"))),out,1);
        byte[] req=t.encode(DvripLightingWire.encode(1,1,1042,"{}"));
        assertEquals(0,req[1]);assertEquals(2,ByteBuffer.wrap(req).order(ByteOrder.LITTLE_ENDIAN).getInt(8));
    }
    @Test public void emptyProbeNegotiatesAndEncrypts()throws Exception{
        ByteArrayOutputStream fixture=new ByteArrayOutputStream();
        fixture.write(frame(1,1021,0,new byte[0]));
        fixture.write(frame(1,1414,0,body("{\"Ret\":100,\"NotEncryptMsgID\":[]}")));
        DvripCompatTransport t=DvripCompatTransport.negotiate(new ByteArrayInputStream(fixture.toByteArray()),new ByteArrayOutputStream(),1);
        byte[] req=t.encode(DvripLightingWire.encode(1,1,1042,"{}"));
        assertEquals(1,req[1]);
        assertArrayEquals(body("{}"),DvripCipher.decode(java.util.Arrays.copyOfRange(req,20,req.length)));
        byte[] encrypted=DvripCipher.encode(body("{\"Ret\":100}"));
        assertEquals("{\"Ret\":100}",t.read(new ByteArrayInputStream(frame(2,1043,1,encrypted)),1043,1).json);
        try{t.read(new ByteArrayInputStream(frame(2,1043,0,body("{\"Ret\":100}"))),1043,1);fail();}
        catch(IOException expected){}
    }
    @Test public void missingReplyDoesNotTriggerClaim()throws Exception{
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try{DvripCompatTransport.negotiate(new ByteArrayInputStream(new byte[0]),out,1);fail();}
        catch(EOFException expected){}
        assertEquals(1020,ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).getShort(14)&65535);
        assertEquals(out.size()-20,ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).getInt(16));
    }
}
