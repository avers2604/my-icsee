package myicsee.app.camera;
import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class DvripSmartFieldTest {
    @Test public void booleanAndIntegerAreNotInterchangeable()throws Exception{
        assertNull(DvripSmartField.HUMAN.read(new JSONObject("{\"Enable\":1}")));
        assertNull(DvripSmartField.TRACKING.read(new JSONObject("{\"Enable\":true}")));
        assertNull(DvripSmartField.SENSITIVITY.read(new JSONObject("{\"Level\":\"4\"}")));
        assertEquals(Integer.valueOf(0),DvripSmartField.HUMAN.read(new JSONObject("{\"Enable\":false}")));
    }
    @Test public void changesOnlyChosenNestedFieldAndPreservesShape()throws Exception{
        JSONArray before=new JSONArray("[{\"Enable\":true,\"Level\":4,\"EventHandler\":{\"BeepEnable\":false,\"AlarmOutEnable\":false}}]");
        JSONArray after=(JSONArray)DvripSmartField.BEEP.patch(before,0,1);
        assertEquals(Integer.valueOf(0),DvripSmartField.BEEP.read(before));
        assertEquals(Integer.valueOf(1),DvripSmartField.BEEP.read(after));
        assertEquals(4,after.getJSONObject(0).getInt("Level"));
        assertTrue(after.getJSONObject(0).getBoolean("Enable"));
        assertFalse(after.getJSONObject(0).getJSONObject("EventHandler").getBoolean("AlarmOutEnable"));
    }
    @Test public void refusesStaleNoopMissingMultichannelAndOutOfRange()throws Exception{
        DvripSmartField f=DvripSmartField.RETURN_TIME;
        JSONObject current=new JSONObject("{\"ReturnTime\":30}");
        assertNull(f.patch(current,31,60));
        assertNull(f.patch(current,30,30));
        assertNull(f.patch(current,30,1801));
        assertNull(f.patch(new JSONObject(),30,60));
        assertNull(f.patch(new JSONArray("[{\"ReturnTime\":30},{\"ReturnTime\":30}]"),30,60));
        assertEquals(60,((JSONObject)f.patch(current,30,60)).getInt("ReturnTime"));
    }
    @Test public void typedFrameTargetsOnlyTheAllowedSection()throws Exception{
        byte[] frame=DvripLightingWire.encodeSmartWrite(1,DvripSmartField.HUMAN,new JSONObject("{\"Enable\":false}"),0,1);
        java.nio.ByteBuffer b=java.nio.ByteBuffer.wrap(frame).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        assertEquals(1040,b.getShort(14)&65535);
        JSONObject payload=new JSONObject(new String(frame,20,frame.length-22,java.nio.charset.StandardCharsets.UTF_8));
        assertEquals("Detect.HumanDetection",payload.getString("Name"));
        assertTrue(payload.getJSONObject("Detect.HumanDetection").getBoolean("Enable"));
        try{DvripLightingWire.encodeSmartWrite(1,DvripSmartField.HUMAN,new JSONObject("{\"Enable\":false}"),1,0);fail();}catch(java.io.IOException expected){}
    }
}
