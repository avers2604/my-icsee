package myicsee.app.camera;

import org.json.*;
import myicsee.core.CameraTuning;
import myicsee.core.RecordingPolicy;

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
    FILE_LENGTH(DvripLightingWire.Section.RECORD,"PacketLength",false,1,120,false),
    RECORD_MODE(DvripLightingWire.Section.RECORD,"RecordMode",false,0,2,false),
    BRIGHTNESS(DvripLightingWire.Section.IMAGE,"Brightness",false,0,100,false),
    CONTRAST(DvripLightingWire.Section.IMAGE,"Contrast",false,0,100,false),
    SATURATION(DvripLightingWire.Section.IMAGE,"Saturation",false,0,100,false),
    HUE(DvripLightingWire.Section.IMAGE,"Hue",false,0,100,false),
    SHARPNESS(DvripLightingWire.Section.IMAGE,"Acutance",false,0,15,false),
    SPEAKER_VOLUME(DvripLightingWire.Section.SPEAKER,"LeftVolume",false,0,100,false),
    MIC_VOLUME(DvripLightingWire.Section.MIC,"LeftVolume",false,1,100,false),
    MOTION_RECORD_SECONDS(DvripLightingWire.Section.MOTION,"RecordLatch",false,5,300,true),
    ALARM_LIGHT_SECONDS(DvripLightingWire.Section.MOTION,"AlarmOutLatch",false,1,120,true),
    WHITE_BRIGHTNESS(DvripLightingWire.Section.WHITE,"Brightness",false,1,100,false),
    WHITE_SECONDS(DvripLightingWire.Section.WHITE,"Duration",false,5,300,false);

    final DvripLightingWire.Section section;
    final String key;
    final boolean bool,nested;
    final int min,max;
    DvripSmartField(DvripLightingWire.Section section,String key,boolean bool,int min,int max,boolean nested){
        this.section=section;this.key=key;this.bool=bool;this.min=min;this.max=max;this.nested=nested;
    }
    boolean valid(int value){return value>=min&&value<=max;}
    boolean toggle(){return min==0&&max==1;}
    private boolean pairedVolume(){return this==SPEAKER_VOLUME||this==MIC_VOLUME;}
    boolean requiresAbility(){return this==ALARM_LIGHT||this==ALARM_LIGHT_SECONDS||this==MOTION_RECORD_SECONDS||this==SPEAKER_VOLUME||this==WHITE_BRIGHTNESS||this==WHITE_SECONDS;}
    boolean allowedBy(DvripAlarmAbilities abilities){
        if(!requiresAbility())return true;
        if(abilities==null)return false;
        switch(this){
            case ALARM_LIGHT:case ALARM_LIGHT_SECONDS:return abilities.light;
            case MOTION_RECORD_SECONDS:return abilities.motion;
            case SPEAKER_VOLUME:return abilities.speaker;
            case WHITE_BRIGHTNESS:case WHITE_SECONDS:return abilities.white;
            default:return false;
        }
    }
    private JSONObject object(Object root){
        if(section==DvripLightingWire.Section.IMAGE){
            if(!(root instanceof JSONArray)||((JSONArray)root).length()!=1)return null;
            JSONArray sections=((JSONArray)root).optJSONArray(0);
            if(sections==null||sections.length()<1||sections.length()>8)return null;
            JSONObject first=sections.optJSONObject(0);
            return first==null?null:first.optJSONObject("VideoColorParam");
        }
        JSONObject channel=DvripLightingStatus.channel(root);
        if(channel==null)return null;
        if(this==DAY_NIGHT)return DvripLightingStatus.channel(channel.opt("DayNightSwitch"));
        if(this==WHITE_SECONDS)return channel.optJSONObject("MoveTrigLight");
        return nested?channel.optJSONObject("EventHandler"):channel;
    }
    Integer read(Object root){
        JSONObject obj=object(root);
        Object value=obj==null?null:obj.opt(key);
        if(this==RECORD_MODE)return RecordingPolicy.mode(value);
        if(this==SHARPNESS)return CameraTuning.sharpness(value);
        if(pairedVolume())return obj==null?null:CameraTuning.pairedVolume(value,obj.opt("RightVolume"),min);
        if(bool)return value instanceof Boolean?((Boolean)value?1:0):null;
        if(!(value instanceof Integer)&&!(value instanceof Long))return null;
        long n=((Number)value).longValue();
        return n>=min&&n<=max?(int)n:null;
    }
    Object patch(Object root,int expected,int target)throws JSONException{
        if(!valid(expected)||!valid(target)||expected==target||!Integer.valueOf(expected).equals(read(root)))return null;
        Object copy=root instanceof JSONArray?new JSONArray(root.toString()):new JSONObject(root.toString());
        JSONObject destination=object(copy);
        if(this==RECORD_MODE){
            destination.put(key,RecordingPolicy.wireMode(target));
        }else if(this==SHARPNESS){
            Integer packed=CameraTuning.patchSharpness(destination.opt(key),expected,target);
            if(packed==null)return null;
            destination.put(key,packed);
        }else if(pairedVolume()){
            destination.put(key,target);destination.put("RightVolume",target);
        }else if(bool)destination.put(key,target==1);else destination.put(key,target);
        return copy;
    }
}
