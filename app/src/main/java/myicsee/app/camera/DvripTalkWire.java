package myicsee.app.camera;

import java.io.IOException;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.json.JSONObject;
import myicsee.core.G711Alaw;

/** Dedicated classic DVRIP talk connection. Only Claim, Start, and bounded audio frames. */
final class DvripTalkWire {
    static final int CLAIM=1434,CLAIM_REPLY=1435,START=1430,DATA=1432;
    static final int MAX_PACKETS=200; // eight seconds at 40 ms per packet
    private static byte[] frame(int sid,int seq,int command,byte[] body)throws IOException{
        if(sid==0||seq<1||seq>MAX_PACKETS+2||body.length>1024)throw new IOException("Talk frame bounds");
        return ByteBuffer.allocate(20+body.length).order(ByteOrder.LITTLE_ENDIAN).put((byte)255).put((byte)0)
            .putShort((short)0).putInt(sid).putInt(seq).putShort((short)0).putShort((short)command).putInt(body.length).put(body).array();
    }
    static byte[] control(int sid,boolean claim)throws Exception{
        JSONObject talk=new JSONObject().put("Action",claim?"Claim":"Start")
            .put("AudioFormat",new JSONObject().put("EncodeType","G711_ALAW"));
        JSONObject body=new JSONObject().put("Name","OPTalk").put("SessionID",String.format(Locale.ROOT,"0x%08x",sid)).put("OPTalk",talk);
        return frame(sid,claim?1:2,claim?CLAIM:START,(body.toString()+"\n\u0000").getBytes(StandardCharsets.UTF_8));
    }
    static byte[] audio(int sid,int index,short[] pcm)throws IOException{
        if(index<0||index>=MAX_PACKETS||pcm.length!=320)throw new IOException("Talk audio bounds");
        return frame(sid,index+3,DATA,G711Alaw.talkPayload(G711Alaw.encodeBlock(pcm)));
    }
}
