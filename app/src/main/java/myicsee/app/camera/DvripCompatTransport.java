package myicsee.app.camera;

import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.security.SecureRandom;
import java.util.*;
import org.json.*;
import myicsee.core.DvripCipher;

/** Optional authenticated-session transport, based on ICSee PTZ's documented XM compatibility. */
final class DvripCompatTransport {
    private final int sid,offset;
    private final boolean encrypted;
    private final Set<Integer> exemptions;
    private DvripCompatTransport(int sid,int offset,boolean encrypted,Set<Integer> exemptions){
        this.sid=sid;this.offset=offset;this.encrypted=encrypted;this.exemptions=exemptions;
    }
    private static byte[] frame(int sid,int sequence,int id,int version,byte[] body)throws IOException{
        if(body.length>DvripLightingWire.MAX)throw new IOException("DVRIP body size");
        return ByteBuffer.allocate(20+body.length).order(ByteOrder.LITTLE_ENDIAN).put((byte)255).put((byte)version)
            .putShort((short)0).putInt(sid).putInt(sequence).putShort((short)0).putShort((short)id)
            .putInt(body.length).put(body).array();
    }
    private static byte[] jsonBody(JSONObject json){
        return (json.toString()+"\n\u0000").getBytes(StandardCharsets.UTF_8);
    }
    static byte[] plainLogin(byte[] packet){byte[] copy=packet.clone();copy[1]=0;return copy;}
    private static final class Raw {
        final int version;final byte[] body;
        Raw(int version,byte[] body){this.version=version;this.body=body;}
    }
    private static Raw receive(InputStream stream,int sid,int seq,int id)throws IOException{
        DataInputStream in=new DataInputStream(stream);
        byte[] header=new byte[20];in.readFully(header);ByteBuffer b=ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        int magic=b.get()&255,version=b.get()&255;
        if(magic!=255||(version!=0&&version!=1)||b.getShort()!=0||b.getInt()!=sid||b.getInt()!=seq||
            b.getShort()!=0||(b.getShort()&65535)!=id)throw new IOException("DVRIP response mismatch");
        int length=b.getInt();if(length<0||length>DvripLightingWire.MAX)throw new IOException("DVRIP response size");
        byte[] body=new byte[length];in.readFully(body);return new Raw(version,body);
    }
    private static String text(byte[] body)throws IOException{
        int end=body.length;
        while(end>0&&(body[end-1]==0||body[end-1]==10||body[end-1]==13||body[end-1]==32||body[end-1]==9))end--;
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(body,0,end)).toString().trim();
    }
    private static JSONObject parse(String text)throws Exception{
        DvripLightingWire.validateJsonBounds(text);
        JSONTokener tokener=new JSONTokener(text);Object v=tokener.nextValue();
        if(!(v instanceof JSONObject)||tokener.nextClean()!=0)throw new IOException("Invalid response");
        return (JSONObject)v;
    }
    static DvripCompatTransport negotiate(InputStream in,OutputStream out,int sid)throws Exception{
        if(sid==0)throw new IOException("Missing authenticated session");
        String session=String.format(Locale.ROOT,"0x%08x",sid);
        int seq=1;
        out.write(frame(sid,seq,1020,0,jsonBody(new JSONObject().put("Name","SystemInfo").put("SessionID",session))));out.flush();
        String probe=text(receive(in,sid,seq,1021).body);
        if(!probe.isEmpty()){
            JSONObject reply=parse(probe);
            if(reply.length()!=0)return new DvripCompatTransport(sid,1,false,Collections.emptySet());
            seq++; // upstream increments sequence for a nonempty JSON body, including {}
        }
        byte[] random=new byte[3];new SecureRandom().nextBytes(random);
        JSONObject parameter=new JSONObject().put("Channel",0).put("CombinMode","CONNECT_ALL").put("StreamType","Main").put("TransMode","TCP");
        JSONObject claim=new JSONObject().put("Name","OPMonitor").put("SessionID",session)
            .put("OPMonitor",new JSONObject().put("Action","Claim").put("Parameter",parameter))
            .put("DHParameter",new JSONObject().put("RandomStrA",Base64.getEncoder().encodeToString(random)));
        out.write(frame(sid,seq,1413,0,jsonBody(claim)));out.flush();
        JSONObject reply=parse(text(receive(in,sid,seq,1414).body));
        int ret=reply.optInt("Ret",-1);
        if(ret!=100&&ret!=515)throw new IOException("Negotiation rejected");
        JSONArray ids=reply.optJSONArray("NotEncryptMsgID");
        if(ids==null||ids.length()>256)throw new IOException("Missing encryption negotiation");
        Set<Integer> exceptions=new HashSet<>();
        for(int i=0;i<ids.length();i++){
            Object v=ids.get(i);if(!(v instanceof Integer)&&!(v instanceof Long))throw new IOException("Invalid message exception");
            long n=((Number)v).longValue();if(n<0||n>65535)throw new IOException("Invalid message exception");
            exceptions.add((int)n);
        }
        return new DvripCompatTransport(sid,seq,true,exceptions);
    }
    byte[] encode(byte[] logical)throws Exception{
        if(logical.length<23)throw new IOException("Invalid logical packet");
        ByteBuffer b=ByteBuffer.wrap(logical).order(ByteOrder.LITTLE_ENDIAN);
        int session=b.getInt(4),seq=b.getInt(8),id=b.getShort(14)&65535,len=b.getInt(16);
        int maxSequence=id==DvripLightingWire.PTZ?DvripLightingWire.MAX_PTZ_SEQUENCE:5;
        if(session!=sid||seq<1||seq>maxSequence||len!=logical.length-20)throw new IOException("Invalid logical packet");
        byte[] body=Arrays.copyOfRange(logical,20,logical.length);
        boolean use=encrypted&&!exemptions.contains(id);
        return frame(sid,seq+offset,id,use?1:0,use?DvripCipher.encode(body):body);
    }
    DvripLightingWire.Frame read(InputStream in,int replyId,int seq)throws Exception{
        Raw raw=receive(in,sid,seq+offset,replyId);
        boolean required=encrypted&&!exemptions.contains(replyId)&&!exemptions.contains(replyId-1);
        byte[] body=raw.body;
        if(required){
            if(raw.version!=1)throw new IOException("Unexpected plaintext response");
            body=DvripCipher.decode(body);
        }else if(encrypted&&raw.version==1&&body.length>0&&body[0]!='{'){
            body=DvripCipher.decode(body);
        }
        // Re-use the existing strict JSON/frame validation with logical sequence numbers.
        return DvripLightingWire.read(new ByteArrayInputStream(frame(sid,seq,replyId,0,body)),replyId,seq);
    }
}
