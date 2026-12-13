package myicsee.app.camera;

import org.json.JSONObject;

/** Strict positive capability evidence; unknown/unsupported never enables a command. */
final class DvripAlarmAbilities {
    final boolean siren, light, motion, speaker, white;
    DvripAlarmAbilities(Object root){
        JSONObject system=root instanceof JSONObject?(JSONObject)root:null;
        JSONObject alarm=system==null?null:system.optJSONObject("AlarmFunction");
        JSONObject other=system==null?null:system.optJSONObject("OtherFunction");
        siren=enabled(alarm,"OneKeyManulAlarm");
        light=enabled(other,"AlarmOutUsedAsLed");
        motion=enabled(alarm,"MotionDetect");
        speaker=enabled(other,"SupportSetVolume");
        white=enabled(other,"SupportCameraWhiteLight");
    }
    private static boolean enabled(JSONObject obj,String key){
        Object value=obj==null?null:obj.opt(key);
        return Boolean.TRUE.equals(value)||Integer.valueOf(1).equals(value)||Long.valueOf(1).equals(value)
            ||"1".equals(value)||"0x00000001".equals(value);
    }
}
