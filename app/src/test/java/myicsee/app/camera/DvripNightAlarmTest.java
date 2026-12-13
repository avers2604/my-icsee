package myicsee.app.camera;
import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;
public class DvripNightAlarmTest {
    @Test public void abilitiesFailClosed()throws Exception{
        assertFalse(new DvripAlarmAbilities(null).siren);
        assertFalse(new DvripAlarmAbilities(new JSONObject("{\"AlarmFunction\":{\"OneKeyManulAlarm\":\"false\"}}")).siren);
        DvripAlarmAbilities a=new DvripAlarmAbilities(new JSONObject("{\"AlarmFunction\":{\"OneKeyManulAlarm\":true},\"OtherFunction\":{\"AlarmOutUsedAsLed\":1}}"));
        assertTrue(a.siren);assertTrue(a.light);
        DvripSmartStatus s=new DvripSmartStatus(null,null,new JSONObject("{\"EventHandler\":{\"AlarmOutEnable\":true}}"));
        assertNull(s.value(DvripSmartField.ALARM_LIGHT));
    }
    @Test public void nestedNightModePreservesOtherFields()throws Exception{
        JSONArray original=new JSONArray("[{\"DayNightSwitch\":{\"SwitchMode\":0,\"Other\":7},\"OpenDNC\":true}]");
        Object changed=DvripSmartField.DAY_NIGHT.patch(original,0,2);
        assertEquals(Integer.valueOf(2),DvripSmartField.DAY_NIGHT.read(changed));
        assertEquals(Integer.valueOf(0),DvripSmartField.DAY_NIGHT.read(original));
        assertEquals(7,((JSONArray)changed).getJSONObject(0).getJSONObject("DayNightSwitch").getInt("Other"));
        assertNull(DvripSmartField.DAY_NIGHT.patch(original,0,4));
    }
    @Test public void sirenPacketHasNarrowCommand()throws Exception{
        byte[] frame=DvripLightingWire.encodeSiren(1,false);
        java.nio.ByteBuffer b=java.nio.ByteBuffer.wrap(frame).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        assertEquals(4000,b.getShort(14)&65535);
        JSONObject p=new JSONObject(new String(frame,20,frame.length-22,java.nio.charset.StandardCharsets.UTF_8));
        assertEquals("ManuIntelAlarm",p.getJSONObject("OPRemoteCtrl").getString("Type"));
        assertEquals("0x00000000",p.getJSONObject("OPRemoteCtrl").getString("msg"));
    }
}
