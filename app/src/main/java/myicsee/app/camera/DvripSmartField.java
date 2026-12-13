package myicsee.app.camera;

import org.json.*;

/** Closed allowlist of known fields; no arbitrary config writes. */
enum DvripSmartField {
    TRACKING(DvripLightingWire.Section.TRACK,"Enable",false,0,1,false),
    RETURN_TIME(DvripLightingWire.Section.TRACK,"ReturnTime",false,3,1800,false),
    HUMAN(DvripLightingWire.Section.HUMAN,"Enable",true,0,1,false),
    BOX(DvripLightingWire.Section.HUMAN,"ShowTrack",true,0,1,false),
    MOTION(DvripLightingWire.Section.MOTION,"Enable",true,0,1,false),
    SENSITIVITY(DvripLightingWire.Section.MOTION,"Level",false,1,6,false),
    BEEP(DvripLightingWire.Section.MOTION,"BeepEnable",true,0,1,true),
    ALARM_LIGHT(DvripLightingWire.Section.MOTION,"AlarmOutEnable",true,0,1,true),
    NIGHT_VISION(DvripLightingWire.Section.EXTENDED,"OpenDNC",true,0,1,false),
    NIGHT_ENHANCE(DvripLightingWire.Section.EXTENDED,"NightEnhance",true,0,1,false),
    DAY_NIGHT(DvripLightingWire.Section.EXTENDED,"SwitchMode",false,0,3,false),
    PRE_RECORD(DvripLightingWire.Section.RECORD,"PreRecord",false,0,30,false),
    FILE_LENGTH(DvripLightingWire.Section.RECORD,"PacketLength",false,1,120,false);

    final DvripLightingWire.Section section;
    final String key;
    final boolean bool,nested;
    final int min,max;
    DvripSmartField(DvripLightingWire.Section section,String key,boolean bool,int min,int max,boolean nested){
        this.section=section;this.key=key;this.bool=bool;this.min=min;this.max=max;this.nested=nested;
    }
    boolean valid(int value){return value>=min&&value<=max;}
    boolean toggle(){return min==0&&max==1;}
    private JSONObject object(Object root){
        JSONObject channel=DvripLightingStatus.channel(root);
        if(channel==null)return null;
        if(this==DAY_NIGHT)return DvripLightingStatus.channel(channel.opt("DayNightSwitch"));
        return nested?channel.optJSONObject("EventHandler"):channel;
    }
    Integer read(Object root){
        JSONObject obj=object(root);
        Object value=obj==null?null:obj.opt(key);
        if(bool)return value instanceof Boolean?((Boolean)value?1:0):null;
        if(!(value instanceof Integer)&&!(value instanceof Long))return null;
        long n=((Number)value).longValue();
        return n>=min&&n<=max?(int)n:null;
    }
    Object patch(Object root,int expected,int target)throws JSONException{
        if(!valid(expected)||!valid(target)||expected==target||!Integer.valueOf(expected).equals(read(root)))return null;
        Object copy=root instanceof JSONArray?new JSONArray(root.toString()):new JSONObject(root.toString());
        JSONObject destination=object(copy);
        if(bool)destination.put(key,target==1);else destination.put(key,target);
        return copy;
    }
}
