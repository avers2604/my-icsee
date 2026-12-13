package myicsee.app.camera;
import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class DvripSmartStatusTest {
    @Test public void decodesStrictSingleChannelFields()throws Exception{
        DvripSmartStatus s=new DvripSmartStatus(new JSONArray("[{\"Enable\":1,\"ReturnTime\":30}]"),
            new JSONArray("[{\"Enable\":true,\"ShowTrack\":false}]"),
            new JSONArray("[{\"Enable\":true,\"Level\":4,\"EventHandler\":{\"BeepEnable\":false,\"AlarmOutEnable\":true}}]"));
        assertEquals(Integer.valueOf(1),s.tracking);assertEquals(Integer.valueOf(30),s.returnTime);
        assertEquals(Boolean.TRUE,s.human);assertEquals(Boolean.FALSE,s.box);
        assertEquals(Boolean.TRUE,s.motion);assertEquals(Integer.valueOf(4),s.sensitivity);
        assertEquals(Boolean.FALSE,s.beep);assertEquals(Boolean.TRUE,s.alarmLight);
    }
    @Test public void rejectsUnknownShapesAndTypes()throws Exception{
        assertNull(DvripSmartStatus.tracking(new JSONObject("{\"Enable\":true}")));
        assertNull(DvripSmartStatus.tracking(new JSONObject("{\"Enable\":\"1\"}")));
        assertNull(DvripSmartStatus.tracking(new JSONArray("[{\"Enable\":1},{\"Enable\":0}]")));
        assertNull(DvripSmartStatus.tracking(new JSONObject("{\"Enable\":2}")));
        assertNull(DvripSmartStatus.patchTracking(new JSONObject("{\"Enable\":0}"),1,0));
        assertNull(DvripSmartStatus.patchTracking(new JSONObject("{\"Enable\":0}"),0,0));
    }
    @Test public void onlyChangesEnableAndPreservesShape()throws Exception{
        JSONArray original=new JSONArray("[{\"Enable\":0,\"ReturnTime\":45,\"Other\":{\"A\":true}}]");
        JSONArray patched=(JSONArray)DvripSmartStatus.patchTracking(original,0,1);
        assertEquals(0,original.getJSONObject(0).getInt("Enable"));
        assertEquals(1,patched.getJSONObject(0).getInt("Enable"));
        assertEquals(45,patched.getJSONObject(0).getInt("ReturnTime"));
        assertTrue(patched.getJSONObject(0).getJSONObject("Other").getBoolean("A"));
    }
}
