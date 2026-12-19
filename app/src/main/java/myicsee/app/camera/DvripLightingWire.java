package myicsee.app.camera;

import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.security.MessageDigest;
import java.util.Locale;
import org.json.JSONObject;
import myicsee.core.DvripJsonGuard;

/** Small, single-use DVRIP-Web subset. Login, named lighting reads and one typed white-light write. */
final class DvripLightingWire {
    static final int PTZ=1400, PTZ_REPLY=1401, MAX_PTZ_SEQUENCE=4096;
    static final int LOGIN=1000,LOGIN_REPLY=1001,READ=1042,READ_REPLY=1043,WRITE=1040,WRITE_REPLY=1041,ABILITY=1360,ABILITY_REPLY=1361,SIREN=4000,SIREN_REPLY=4001,FILE_QUERY=1440,FILE_REPLY=1441,INFO=1020,INFO_REPLY=1021,MAX=32768;
    enum Section {
        PARAMETERS("Camera.Param"),EXTENDED("Camera.ParamEx"),
        TRACK("Detect.DetectTrack"),HUMAN("Detect.HumanDetection"),MOTION("Detect.MotionDetect"),
        RECORD("Record"),IMAGE("AVEnc.VideoColor"),SPEAKER("fVideo.Volume"),MIC("fVideo.InVolume"),MIC_ALT("fVideo.VolumeIn"),WHITE("Camera.WhiteLight");
        final String key;Section(String key){this.key=key;}
    }
    static String sofia(String password)throws Exception{
        byte[] digest=MessageDigest.getInstance("MD5").digest(password.getBytes(StandardCharsets.UTF_8));
        String alphabet="0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
        StringBuilder out=new StringBuilder(8);
        for(int i=0;i<digest.length;i+=2)out.append(alphabet.charAt(((digest[i]&255)+(digest[i+1]&255))%62));
        return out.toString();
    }
    static byte[] encode(int session,int sequence,int id,String json)throws IOException{
        if(!((id==LOGIN&&session==0&&sequence==0)||(id==READ&&session!=0&&sequence>=1&&sequence<=5)))
            throw new IOException("DVRIP request denied");
        return encodeFrame(session,sequence,id,json);
    }
    /** Typed XM motor protocol only. No presets, arbitrary commands, or inferred lens mapping. */
    static byte[] pan(int sid,int sequence,OnvifMediaCodec.Direction direction)throws Exception{
        if(sid==0||(sequence!=1&&sequence!=2)||(sequence==2&&direction!=null))throw new IOException("Invalid PTZ action");
        return panSession(sid,sequence,direction);
    }
    static byte[] panSession(int sid,int sequence,OnvifMediaCodec.Direction direction)throws Exception{
        if(sid==0||sequence<1||sequence>MAX_PTZ_SEQUENCE||(sequence==MAX_PTZ_SEQUENCE&&direction!=null))
            throw new IOException("Invalid session PTZ action");
        return panPacket(sid,sequence,direction,direction==null);
    }
    static byte[] panStop(int sid,int sequence,OnvifMediaCodec.Direction previous)throws Exception{
        if(sid==0||sequence<2||sequence>MAX_PTZ_SEQUENCE||previous==null)throw new IOException("Invalid paired PTZ stop");
        return panPacket(sid,sequence,previous,true);
    }
    private static byte[] panPacket(int sid,int sequence,OnvifMediaCodec.Direction direction,boolean stop)throws Exception{
        // A paired Stop repeats the direction and speed and changes Preset to -1.
        // An independent Stop uses the existing XM fallback when no direction is known.
        String action=direction==null?"DirectionUp":switch(direction){
            case LEFT -> "DirectionLeft";
            case RIGHT -> "DirectionRight";
            case UP -> "DirectionUp";
            case DOWN -> "DirectionDown";
        };
        JSONObject params=new JSONObject().put("Channel",0).put("Step",3)
            .put("Preset",stop?-1:65535).put("Tour",0).put("MenuOpts","Enter").put("Pattern","SetBegin")
            .put("POINT",new JSONObject().put("bottom",0).put("left",0).put("right",0).put("top",0))
            .put("AUX",new JSONObject().put("Number",0).put("Status","On"));
        JSONObject body=new JSONObject().put("Command",action).put("Parameter",params);
        JSONObject request=new JSONObject().put("Name","OPPTZControl").put("OPPTZControl",body)
            .put("SessionID",String.format(Locale.ROOT,"0x%08x",sid));
        return encodeFrame(sid,sequence,PTZ,request.toString());
    }
    static int returnCode(JSONObject response)throws IOException{
        Object value=response.opt("Ret");
        if(value instanceof Integer && (Integer)value>=0 && (Integer)value<=65535)return (Integer)value;
        if(value instanceof String && ((String)value).matches("[0-9]{1,5}")){
            int code=Integer.parseInt((String)value);
            if(code<=65535)return code;
        }
        throw new IOException("Malformed DVRIP return code");
    }
    static boolean success(int code){return code==100||code==515;}
    static void confirmPan(Frame frame,JSONObject ack,int sid,int seq)throws IOException{
        // Some XM firmware sends Name="" in 1401 replies. Correlate by the full header and SessionID.
        Object name=ack.opt("Name");
        if(frame.id!=PTZ_REPLY||frame.sequence!=seq||frame.session!=sid||
            session(ack.optString("SessionID",""))!=sid||!("".equals(name)||"OPPTZControl".equals(name))||
            !success(returnCode(ack)))throw new IOException("PTZ command not confirmed");
    }
    static byte[] encodeWhiteWrite(int session,Object freshRoot,String expected,String target)throws Exception{
        if(session==0)throw new IOException("DVRIP session");
        Object patched=DvripWhiteLight.patch(freshRoot,expected,target);
        if(patched==null)throw new IOException("DVRIP white light transition denied");
        String key=Section.EXTENDED.key;
        JSONObject envelope=new JSONObject().put("Name",key).put(key,patched)
            .put("SessionID",String.format(Locale.ROOT,"0x%08x",session));
        return encodeFrame(session,2,WRITE,envelope.toString());
    }
    static byte[] encodeTrackingWrite(int session,Object fresh,int expected,int target)throws Exception{
        return encodeSmartWrite(session,DvripSmartField.TRACKING,fresh,expected,target);
    }
    static byte[] encodeSmartWrite(int session,DvripSmartField field,Object fresh,int expected,int target)throws Exception{
        return encodeSmartWrite(session,2,field,fresh,expected,target);
    }
    static byte[] encodeSmartWrite(int session,int sequence,DvripSmartField field,Object fresh,int expected,int target)throws Exception{
        if(session==0||field==null||(sequence!=2&&sequence!=3))throw new IOException("DVRIP session or field");
        Object patched=field.patch(fresh,expected,target);
        if(patched==null)throw new IOException("DVRIP smart transition denied");
        String key=field.section.key;
        JSONObject envelope=new JSONObject().put("Name",key).put(key,patched)
            .put("SessionID",String.format(Locale.ROOT,"0x%08x",session));
        return encodeFrame(session,sequence,WRITE,envelope.toString());
    }
    static byte[] encodeAbility(int session,int sequence)throws Exception{
        if(session==0||(sequence!=1&&sequence!=5))throw new IOException("Ability request denied");
        JSONObject query=new JSONObject().put("Name","SystemFunction").put("SessionID",String.format(Locale.ROOT,"0x%08x",session));
        return encodeFrame(session,sequence,ABILITY,query.toString());
    }
    static byte[] encodeSiren(int session,boolean on)throws Exception{
        if(session==0)throw new IOException("DVRIP session");
        JSONObject body=new JSONObject().put("Type","ManuIntelAlarm").put("msg",on?"0x00000001":"0x00000000")
            .put("P1","0x00000000").put("P2","0x00000000");
        JSONObject envelope=new JSONObject().put("Name","OPRemoteCtrl").put("SessionID",String.format(Locale.ROOT,"0x%08x",session)).put("OPRemoteCtrl",body);
        return encodeFrame(session,2,SIREN,envelope.toString());
    }
    static byte[] encodeSystemInfo(int sid)throws Exception{return encodeDiagnosticInfo(sid,false);}
    static byte[] encodeDiagnosticInfo(int sid,boolean storage)throws Exception{
        if(sid==0)throw new IOException("Diagnostic session");
        JSONObject query=new JSONObject().put("Name",storage?"StorageInfo":"SystemInfo").put("SessionID",String.format(Locale.ROOT,"0x%08x",sid));
        return encodeFrame(sid,1,INFO,query.toString());
    }
    static byte[] encodeArchive(int sid,int seq,java.time.LocalDate day,String codec)throws Exception{
        if(seq<1||seq>4)throw new IOException("Legacy archive sequence");
        return encodeArchive(sid,seq,day,codec,0);
    }
    static byte[] encodeArchive(int sid,int seq,java.time.LocalDate day,String codec,int channel)throws Exception{
        if(sid==0||seq<1||seq>5||channel<0||channel>=64||day==null||(!"h264".equals(codec)&&!"h265".equals(codec)))throw new IOException("Archive query denied");
        JSONObject query=new JSONObject().put("BeginTime",DvripArchiveCatalog.wireTime(day.atStartOfDay()))
            .put("EndTime",DvripArchiveCatalog.wireTime(day.plusDays(1).atStartOfDay().minusSeconds(1)))
            .put("Channel",channel).put("DriverTypeMask","0x0000FFFF").put("Event","*").put("Type",codec).put("StreamType","0x00000000");
        JSONObject envelope=new JSONObject().put("Name","OPFileQuery").put("SessionID",String.format(Locale.ROOT,"0x%08x",sid)).put("OPFileQuery",query);
        return encodeFrame(sid,seq,FILE_QUERY,envelope.toString());
    }
    static byte[] encodeAlarm(int session,int seq,boolean subscribe)throws Exception{
        if(session==0||seq<1||seq>128||(subscribe&&seq!=1)||(!subscribe&&seq==1))throw new IOException("Alarm request denied");
        JSONObject body=new JSONObject().put("Name",subscribe?"":"KeepAlive")
            .put("SessionID",String.format(Locale.ROOT,"0x%08x",session));
        return encodeFrame(session,seq,subscribe?1500:1006,body.toString());
    }
    private static byte[] encodeFrame(int session,int sequence,int id,String json)throws IOException{
        byte[] bytes=json.getBytes(StandardCharsets.UTF_8);
        if(bytes.length<2||bytes.length>MAX-2)throw new IOException("DVRIP length");
        ByteBuffer b=ByteBuffer.allocate(20+bytes.length+2).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte)255).put((byte)1).putShort((short)0).putInt(session).putInt(sequence)
            .putShort((short)0).putShort((short)id).putInt(bytes.length+2).put(bytes).put((byte)10).put((byte)0);
        return b.array();
    }
    static final class Frame {
        final int session,sequence,id;final String json;
        Frame(int session,int sequence,int id,String json){this.session=session;this.sequence=sequence;this.id=id;this.json=json;}
    }
    static Frame read(InputStream raw,int expectedId,int sequence)throws IOException{
        byte[] header=DvripPacketInput.readExact(raw,20);
        ByteBuffer b=ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        int magic=b.get()&255,type=b.get()&255;short reserved=b.getShort();
        int sid=b.getInt(),seq=b.getInt();short reserved2=b.getShort();int id=b.getShort()&65535,len=b.getInt();
        if(magic!=255||(type!=0&&type!=1)||reserved!=0||reserved2!=0||id!=expectedId||seq!=sequence||
            (id!=LOGIN_REPLY&&id!=READ_REPLY&&!(id==PTZ_REPLY&&sequence>=1&&sequence<=MAX_PTZ_SEQUENCE)&&!(id==FILE_REPLY&&sequence>=1&&sequence<=5)&&!(id==INFO_REPLY&&sequence==1)&&!(id==DvripTalkWire.CLAIM_REPLY&&sequence==1)&&!(id==WRITE_REPLY&&(sequence==2||sequence==3))&&!(id==ABILITY_REPLY&&(sequence==1||sequence==5))&&!(id==SIREN_REPLY&&sequence==2))||len<3||len>MAX)throw new IOException("DVRIP response header");
        byte[] payload=DvripPacketInput.readExact(raw,len);
        if(payload[len-1]!=0)throw new IOException("DVRIP terminator");
        int end=len-1;if(end>0&&payload[end-1]==10)end--;
        String json=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(payload,0,end)).toString();
        validateJsonBounds(json);return new Frame(sid,seq,id,json);
    }
    /** Strict bounded object syntax, including decoded duplicate keys, before JSONObject parsing. */
    static void validateJsonBounds(String json)throws IOException{
        if(json==null||!DvripJsonGuard.valid(json))throw new IOException("Invalid DVRIP JSON");
    }
    static int session(String raw)throws IOException{
        if(raw==null||!raw.matches("0[xX][0-9a-fA-F]{1,8}"))throw new IOException("Invalid session");
        long number=Long.parseLong(raw.substring(2),16);if(number==0)throw new IOException("Empty session");
        return (int)number;
    }
}
