package myicsee.app.camera;

import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class DvripTuningFieldTest {
    @Test public void imagePreservesOtherTimeSectionsAndPackedBits()throws Exception{
        JSONArray root=new JSONArray("[[{\"VideoColorParam\":{\"Acutance\":3848,\"Brightness\":50}},{\"VideoColorParam\":{\"Brightness\":80}}]]");
        JSONArray changed=(JSONArray)DvripSmartField.SHARPNESS.patch(root,8,2);
        assertNotNull(changed);
        assertEquals(3842,changed.getJSONArray(0).getJSONObject(0).getJSONObject("VideoColorParam").getInt("Acutance"));
        assertEquals(root.getJSONArray(0).getJSONObject(1).toString(),changed.getJSONArray(0).getJSONObject(1).toString());
        assertEquals(Integer.valueOf(8),DvripSmartField.SHARPNESS.read(root));
        assertNull(DvripSmartField.SHARPNESS.patch(root,7,2));
        assertNull(DvripSmartField.BRIGHTNESS.read(new JSONArray("[[],[]]")));
    }
    @Test public void pairedVolumeRequiresBothValuesAndPreservesShape()throws Exception{
        JSONArray root=new JSONArray("[{\"LeftVolume\":50,\"RightVolume\":50,\"AudioMode\":\"Single\"}]");
        JSONArray changed=(JSONArray)DvripSmartField.SPEAKER_VOLUME.patch(root,50,65);
        assertEquals(65,changed.getJSONObject(0).getInt("LeftVolume"));
        assertEquals(65,changed.getJSONObject(0).getInt("RightVolume"));
        assertEquals("Single",changed.getJSONObject(0).getString("AudioMode"));
        assertNull(DvripSmartField.SPEAKER_VOLUME.patch(new JSONObject("{\"LeftVolume\":50,\"RightVolume\":51}"),50,60));
        assertNull(DvripSmartField.MIC_VOLUME.patch(root,50,0));
    }
    @Test public void durationAndAbilities()throws Exception{
        JSONObject root=new JSONObject("{\"MoveTrigLight\":{\"Duration\":30},\"Brightness\":60}");
        JSONObject updated=(JSONObject)DvripSmartField.WHITE_SECONDS.patch(root,30,45);
        assertEquals(45,updated.getJSONObject("MoveTrigLight").getInt("Duration"));
        assertEquals(60,updated.getInt("Brightness"));
        assertFalse(DvripSmartField.WHITE_SECONDS.allowedBy(new DvripAlarmAbilities(null)));
        assertTrue(DvripSmartField.WHITE_SECONDS.allowedBy(new DvripAlarmAbilities(new JSONObject("{\"OtherFunction\":{\"SupportCameraWhiteLight\":true}}"))));
        assertFalse(DvripSmartField.SPEAKER_VOLUME.allowedBy(new DvripAlarmAbilities(null)));
    }
}
