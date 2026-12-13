package myicsee.app.camera;

import org.json.*;

/** Report observed fields only, never infer an LED state or issue a write. */
final class DvripLightingStatus {
    final String white,dayNight,legacy;
    final boolean paramRead,paramExRead;
    private DvripLightingStatus(String white,String dayNight,String legacy,boolean paramRead,boolean paramExRead){
        this.white=white;this.dayNight=dayNight;this.legacy=legacy;this.paramRead=paramRead;this.paramExRead=paramExRead;
    }
    static JSONObject channel(Object value){
        if(value instanceof JSONArray){
            JSONArray arr=(JSONArray)value;
            return arr.length()==1?arr.optJSONObject(0):null; // no guessed channel on NVR/multi-channel
        }
        if(value instanceof JSONObject)return (JSONObject)value;
        return null;
    }
    private static String observed(Object value){
        if(!(value instanceof String)&&!(value instanceof Number)&&!(value instanceof Boolean))return null;
        String s=String.valueOf(value);
        return s.matches("[A-Za-z0-9_ .-]{1,32}")?s:null;
    }
    static DvripLightingStatus from(JSONObject param,JSONObject ex){
        JSONObject white=ex==null?null:ex.optJSONObject("WhiteLight");
        JSONObject day=ex==null?null:channel(ex.opt("DayNightSwitch"));
        return new DvripLightingStatus(white==null?null:observed(white.opt("WorkMode")),
            day==null?null:observed(day.opt("SwitchMode")),param==null?null:observed(param.opt("DayNightColor")),
            param!=null,ex!=null);
    }
}
