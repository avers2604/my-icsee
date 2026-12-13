package myicsee.app.camera;
import org.json.*;
import org.junit.Test;
import java.time.*;
import java.nio.*;
import static org.junit.Assert.*;
public class DvripArchiveCatalogTest {
    @Test public void cameraLocalTimeAndSize() {
        assertEquals(LocalDateTime.of(2026,1,2,0,0),DvripArchiveCatalog.cameraTime("2026-01-01 24:00:00"));
        assertNull(DvripArchiveCatalog.cameraTime("2026-02-30 12:00:00"));
        assertEquals(Long.valueOf(16384),DvripArchiveCatalog.bytes("0x10"));
        assertNull(DvripArchiveCatalog.bytes(Long.MAX_VALUE));
    }
    @Test public void crossMidnightDedupAndPartial()throws Exception{
        LocalDate day=LocalDate.of(2026,1,2);
        DvripArchiveCatalog c=new DvripArchiveCatalog(day);
        JSONObject row=new JSONObject().put("FileName","/record/a.h264").put("BeginTime","2026-01-01 23:59:00").put("EndTime","2026-01-02 00:01:00");
        JSONObject page=new JSONObject().put("Ret",100).put("OPFileQuery",new JSONArray().put(row));
        c.accept(page,day,"h264");c.accept(page,day.minusDays(1),"h264");
        assertEquals(1,c.entries().size());assertTrue(c.partial());
        c.accept(new JSONObject().put("Ret",109),day,"h265");c.accept(new JSONObject().put("Ret",119),day.minusDays(1),"h265");
        assertFalse(c.partial());c.incomplete();assertTrue(c.partial());
    }
    @Test public void saturatedAndInvalidMetadataStayPartial()throws Exception{
        LocalDate day=LocalDate.of(2026,1,2);
        DvripArchiveCatalog c=new DvripArchiveCatalog(day);
        c.accept(new JSONObject().put("Ret",111).put("FileList",new JSONArray()),day,"h264");
        assertTrue(c.partial());assertTrue(c.entries().isEmpty());
    }
    @Test public void queryIsReadOnlyAndBounded()throws Exception{
        byte[] frame=DvripLightingWire.encodeArchive(1,1,LocalDate.of(2026,1,2),"h265");
        assertEquals(1440,ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN).getShort(14)&65535);
        JSONObject root=new JSONObject(new String(frame,20,frame.length-22,java.nio.charset.StandardCharsets.UTF_8));
        assertEquals("2026-01-02 23:59:59",root.getJSONObject("OPFileQuery").getString("EndTime"));
        assertEquals(0,root.getJSONObject("OPFileQuery").getInt("Channel"));
        try{DvripLightingWire.encodeArchive(1,5,LocalDate.now(),"h264");fail();}catch(java.io.IOException expected){}
    }
}
