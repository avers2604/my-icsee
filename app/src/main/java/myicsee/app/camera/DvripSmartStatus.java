package myicsee.app.camera;

import org.json.*;

/** Conservative single-channel smart configuration decoding. No guessed fields or coercion. */
final class DvripSmartStatus {
    final Integer tracking,returnTime,sensitivity;
    final Boolean human,motion,beep,alarmLight,box;
    final Integer nightVision,nightEnhance,dayNight;
    final DvripAlarmAbilities abilities;
    DvripSmartStatus(Object track,Object person,Object detect){
        this(track,person,detect,null,null);
    }
    DvripSmartStatus(Object track,Object person,Object detect,Object extended,Object system){
        abilities=new DvripAlarmAbilities(system);
        nightVision=DvripSmartField.NIGHT_VISION.read(extended);
        nightEnhance=DvripSmartField.NIGHT_ENHANCE.read(extended);
        dayNight=DvripSmartField.DAY_NIGHT.read(extended);
        JSONObject t=DvripLightingStatus.channel(track),h=DvripLightingStatus.channel(person),m=DvripLightingStatus.channel(detect);
        tracking=integer(t,"Enable",0,1);
        returnTime=integer(t,"ReturnTime",3,1800);
        human=bool(h,"Enable");box=bool(h,"ShowTrack");
        motion=bool(m,"Enable");sensitivity=integer(m,"Level",1,6);
        JSONObject event=m==null?null:m.optJSONObject("EventHandler");
        beep=bool(event,"BeepEnable");alarmLight=bool(event,"AlarmOutEnable");
    }
    private static Integer integer(JSONObject root,String key,int min,int max){
        Object value=root==null?null:root.opt(key);
        if(!(value instanceof Integer)&&!(value instanceof Long))return null;
        long n=((Number)value).longValue();
        return n>=min&&n<=max?(int)n:null;
    }
    private static Boolean bool(JSONObject root,String key){
        Object value=root==null?null:root.opt(key);
        return value instanceof Boolean?(Boolean)value:null;
    }
    Integer value(DvripSmartField field){
        switch(field){
            case TRACKING:return tracking;
            case RETURN_TIME:return returnTime;
            case HUMAN:return human==null?null:human?1:0;
            case BOX:return box==null?null:box?1:0;
            case MOTION:return motion==null?null:motion?1:0;
            case SENSITIVITY:return sensitivity;
            case BEEP:return beep==null?null:beep?1:0;
            case ALARM_LIGHT:return !abilities.light||alarmLight==null?null:alarmLight?1:0;
            case NIGHT_VISION:return nightVision;
            case NIGHT_ENHANCE:return nightEnhance;
            case DAY_NIGHT:return dayNight;
            default:return null;
        }
    }
    static Integer tracking(Object root){return DvripSmartField.TRACKING.read(root);}
    static Object patchTracking(Object fresh,int expected,int target)throws JSONException{
        return DvripSmartField.TRACKING.patch(fresh,expected,target);
    }
}
