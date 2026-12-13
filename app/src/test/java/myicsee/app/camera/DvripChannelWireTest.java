package myicsee.app.camera;
import org.junit.Test;
import org.json.JSONObject;
import java.nio.*;
import java.time.LocalDate;
import static org.junit.Assert.*;
public class DvripChannelWireTest {
    @Test public void infoAndExplicitChannel()throws Exception{
        byte[] info=DvripLightingWire.encodeSystemInfo(1);
        assertEquals(1020,ByteBuffer.wrap(info).order(ByteOrder.LITTLE_ENDIAN).getShort(14)&65535);
        byte[] query=DvripLightingWire.encodeArchive(1,5,LocalDate.of(2026,1,1),"h264",1);
        assertEquals(1440,ByteBuffer.wrap(query).order(ByteOrder.LITTLE_ENDIAN).getShort(14)&65535);
        JSONObject j=new JSONObject(new String(query,20,query.length-22,java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(1,j.getJSONObject("OPFileQuery").getInt("Channel"));
        try{DvripLightingWire.encodeArchive(1,5,LocalDate.now(),"h264",64);fail();}catch(java.io.IOException expected){}
    }
}
