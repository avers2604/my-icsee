package myicsee.app.camera;

import org.json.*;

/** Narrow single-channel white LED transition. No day/night or other setting changes. */
final class DvripWhiteLight {
    private DvripWhiteLight(){}
    static String mode(Object root){
        JSONObject ch=DvripLightingStatus.channel(root);
        JSONObject white=ch==null?null:ch.optJSONObject("WhiteLight");
        Object value=white==null?null:white.opt("WorkMode");
        return "Open".equals(value)||"Close".equals(value)?(String)value:null;
    }
    static String opposite(String mode){
        return "Open".equals(mode)?"Close":"Close".equals(mode)?"Open":null;
    }
    static Object patch(Object root,String expected,String target)throws JSONException{
        if(expected==null||!targetMatches(expected,target)||!expected.equals(mode(root)))return null;
        Object copy=root instanceof JSONArray?new JSONArray(root.toString()):new JSONObject(root.toString());
        DvripLightingStatus.channel(copy).getJSONObject("WhiteLight").put("WorkMode",target);
        return copy;
    }
    private static boolean targetMatches(String expected,String target){
        String opposite=opposite(expected);return opposite!=null&&opposite.equals(target);
    }
}
