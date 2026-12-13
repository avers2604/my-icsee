package myicsee.app.camera;

import org.junit.Test;
import org.json.*;
import java.io.*;
import java.nio.*;
import static org.junit.Assert.*;

public class DvripWhiteLightTest {
    @Test public void modifiesOnlyKnownFieldAndKeepsArrayShape() throws Exception {
        JSONArray root=new JSONArray("[{\"WhiteLight\":{\"WorkMode\":\"Close\",\"Brightness\":42},\"Other\":{\"Enabled\":true}}]");
        Object patched=DvripWhiteLight.patch(root,"Close","Open");
        assertTrue(patched instanceof JSONArray);
        JSONObject ch=((JSONArray)patched).getJSONObject(0);
        assertEquals("Open",ch.getJSONObject("WhiteLight").getString("WorkMode"));
        assertEquals(42,ch.getJSONObject("WhiteLight").getInt("Brightness"));
        assertTrue(ch.getJSONObject("Other").getBoolean("Enabled"));
        assertEquals("Close",root.getJSONObject(0).getJSONObject("WhiteLight").getString("WorkMode"));
    }
    @Test public void refusesUnknownModesAndStaleOrMultipleChannels() throws Exception {
        for(String json:new String[]{"[{\"WhiteLight\":{\"WorkMode\":\"Auto\"}}]","[{\"WhiteLight\":{\"WorkMode\":\"Open\"}}]","[{\"WhiteLight\":{\"WorkMode\":\"Close\"}},{}]","[{\"WhiteLight\":{\"WorkMode\":0}}]","[{}]"}){
            assertNull(DvripWhiteLight.patch(new JSONArray(json),"Close","Open"));
        }
        assertNull(DvripWhiteLight.patch(new JSONObject("{\"WhiteLight\":{\"WorkMode\":\"Close\"}}"),"Close","Auto"));
    }
    @Test public void supportsSingleObjectAndChecksReadback() throws Exception {
        JSONObject root=new JSONObject("{\"WhiteLight\":{\"WorkMode\":\"Open\"}}");
        assertEquals("Close",DvripWhiteLight.mode(DvripWhiteLight.patch(root,"Open","Close")));
        assertNull(DvripWhiteLight.mode(new JSONObject("{\"WhiteLight\":{\"WorkMode\":\"Auto\"}}")));
    }
    @Test public void onlyTypedWriteCanEncodeSet() throws Exception {
        JSONObject root=new JSONObject("{\"WhiteLight\":{\"WorkMode\":\"Close\"}}");
        byte[] bytes=DvripLightingWire.encodeWhiteWrite(7,root,"Close","Open");
        assertEquals(1040,ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getShort(14)&65535);
        assertTrue(new String(bytes,20,bytes.length-22,java.nio.charset.StandardCharsets.UTF_8).contains("Camera.ParamEx"));
        try{DvripLightingWire.encodeWhiteWrite(7,root,"Open","Close");fail();}catch(IOException expected){}
        try{DvripLightingWire.encode(7,2,1040,"{}");fail();}catch(IOException expected){}
    }
}
