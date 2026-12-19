package myicsee.app.camera;

import android.content.Context;
import android.Manifest;
import android.content.pm.PackageManager;
import android.net.Network;
import android.os.*;
import myicsee.core.DvripAttemptGuard;
import myicsee.core.TalkDrain;
import myicsee.core.ChannelPolicy;
import myicsee.core.AlarmWire;
import myicsee.core.ArchivePlaybackWire;
import org.json.*;
import java.io.*;
import java.net.*;
import java.util.Locale;

/** Explicit authenticated diagnostic and one narrow white LED change; fixed local port. */
final class DvripLightingClient implements AutoCloseable {
    private static final DvripAttemptGuard GUARD=new DvripAttemptGuard(SystemClock::elapsedRealtime);
    static DvripAttemptGuard.Status loginStatus(String host){return GUARD.status(host);}
    static final class LoginDenied extends IOException {
        final int code;
        LoginDenied(int code){super("DVRIP login denied");this.code=code;}
    }
    static final class Cooldown extends IOException { Cooldown(){super("DVRIP retry cooldown");} }
    private static final class Attempt { Integer code; }
    private final Context context;private final CameraProfile camera;
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile boolean closed;private Socket socket;
    private final boolean compatibilityMode;
    private boolean remember;
    void rememberOnSuccess(boolean enabled){remember=enabled;}
    private volatile DvripTalkCapture capture;
    private boolean talkMode,playbackMode,alarmMode;
    private XmPtzSession ptz;
    private long alarmDuration=30000L;
    private DvripCompatTransport transport;
    DvripLightingClient(Context context,CameraProfile camera){this(context,camera,false);}
    DvripLightingClient(Context context,CameraProfile camera,boolean compatibilityMode){this.context=context.getApplicationContext();this.camera=camera;this.compatibilityMode=compatibilityMode;}
    private synchronized void own(Socket next)throws IOException{
        if(closed){next.close();throw new IOException("Closed");}socket=next;
    }
    private void check(Network network)throws IOException{
        if(closed||!network.equals(CameraReachability.network(context,camera)))throw new IOException("LAN unavailable");
    }
    private static JSONObject object(DvripLightingWire.Frame frame)throws Exception{
        JSONTokener tokener=new JSONTokener(frame.json);
        Object value=tokener.nextValue();
        if(!(value instanceof JSONObject)||tokener.nextClean()!=0)throw new IOException("JSON response");
        return (JSONObject)value;
    }
    private void sendPacket(Socket s,byte[] packet)throws Exception{
        if(transport!=null)packet=transport.encode(packet);
        else if((compatibilityMode||talkMode)&&((packet[14]&255)|((packet[15]&255)<<8))==DvripLightingWire.LOGIN)packet=DvripCompatTransport.plainLogin(packet);
        s.getOutputStream().write(packet);s.getOutputStream().flush();
    }
    private DvripLightingWire.Frame readPacket(Socket s,int reply,int seq)throws Exception{
        return transport==null?DvripLightingWire.read(s.getInputStream(),reply,seq):transport.read(s.getInputStream(),reply,seq);
    }
    private DvripLightingWire.Frame exchange(Socket s,int session,int seq,int command,int reply,JSONObject payload)throws Exception{
        sendPacket(s,DvripLightingWire.encode(session,seq,command,payload.toString()));
        return readPacket(s,reply,seq);
    }
    private interface SessionTask<T>{ T run(Socket socket,Network network,int sid,String session)throws Exception; }
    private <T> T session(String username,String password,SessionTask<T> task)throws Exception{
        if(!GUARD.begin(camera.host()))throw new Cooldown();
        Attempt attempt=new Attempt();
        try{return sessionOnce(username,password,task,attempt);}
        finally{GUARD.finish(camera.host(),attempt.code);}
    }
    private <T> T sessionOnce(String username,String password,SessionTask<T> task,Attempt attempt)throws Exception{
        if(!ControlFields.valid(username,password))
            throw new IOException("Invalid credentials");
        Network network=CameraReachability.network(context,camera);if(network==null)throw new IOException("No LAN");
        InetAddress peer=ConnectLan.parsePrivateV4(camera.host());
        if(peer==null)throw new IOException("Invalid DVRIP address");
        Socket s=CameraReachability.socket(context,network,peer);own(s);
        Runnable deadline=this::close;
        try{
            if(!main.postDelayed(deadline,playbackMode?75000:alarmMode?alarmDuration+15000L:talkMode?18000:12000))
                throw new IOException("Session deadline unavailable");
            check(network);CameraReachability.connect(context,network,s,peer,34567,2500);
            if(ptz!=null){
                if(ptz.closed())throw new IOException("PTZ cancelled");
                s.setTcpNoDelay(true);
            }
            s.setSoTimeout(2500);check(network);
            JSONObject login=new JSONObject().put("EncryptType","MD5").put("LoginType","DVRIP-Web")
                .put("UserName",username).put("PassWord",DvripLightingWire.sofia(password));
            DvripLightingWire.Frame first=exchange(s,0,0,DvripLightingWire.LOGIN,DvripLightingWire.LOGIN_REPLY,login);
            JSONObject response=object(first);
            int ret=DvripLightingWire.returnCode(response);
            if(!DvripLightingWire.success(ret)){attempt.code=ret;throw new LoginDenied(ret);}
            int sid=DvripLightingWire.session(response.optString("SessionID",""));
            if(first.session!=0&&first.session!=sid)throw new IOException("Session mismatch");
            attempt.code=100;
            String session=String.format(Locale.ROOT,"0x%08x",sid);
            if(compatibilityMode){check(network);transport=DvripCompatTransport.negotiate(s.getInputStream(),s.getOutputStream(),sid);check(network);}
            if(ptz!=null){
                // Login keeps the usual timeout. Allow the last hold and both replies to finish.
                main.removeCallbacks(deadline);
                if(!main.postDelayed(deadline,XmPtzSession.MAX_SESSION_MS+12000L))
                    throw new IOException("Session deadline unavailable");
            }
            T result=task.run(s,network,sid,session);
            if(remember&&!closed&&!CameraVault.rememberControls(context,camera,username,password)){
                main.post(()->android.widget.Toast.makeText(context,myicsee.app.R.string.save_error,android.widget.Toast.LENGTH_SHORT).show());
            }
            return result;
        }finally{main.removeCallbacks(deadline);close();}
    }
    private JSONObject checkedReply(DvripLightingWire.Frame frame,int sid,DvripLightingWire.Section section)throws Exception{
        JSONObject reply=object(frame);
        if(frame.session!=sid||DvripLightingWire.session(reply.optString("SessionID",""))!=sid||!section.key.equals(reply.optString("Name","")))
            throw new IOException("Response mismatch");
        return reply;
    }
    private Object readConfig(Socket s,Network network,int sid,String session,int seq,DvripLightingWire.Section section)throws Exception{
        check(network);
        JSONObject query=new JSONObject().put("Name",section.key).put(section.key,new JSONObject()).put("SessionID",session);
        JSONObject reply=checkedReply(exchange(s,sid,seq,DvripLightingWire.READ,DvripLightingWire.READ_REPLY,query),sid,section);
        return Integer.valueOf(100).equals(reply.opt("Ret")) ? reply.opt(section.key) : null;
    }
    DvripLightingStatus inspect(String username,String password)throws Exception{
        return session(username,password,(s,network,sid,session)->{
            JSONObject[] configs=new JSONObject[2];int index=0;
            for(DvripLightingWire.Section section:new DvripLightingWire.Section[]{DvripLightingWire.Section.PARAMETERS,DvripLightingWire.Section.EXTENDED}){
                configs[index]=DvripLightingStatus.channel(readConfig(s,network,sid,session,index+1,section));
                index++;
            }
            check(network);return DvripLightingStatus.from(configs[0],configs[1]);
        });
    }
    enum Change { VERIFIED, NOT_SENT, UNCERTAIN }
    Change setWhite(String username,String password,String expected,String target)throws Exception{
        if(target==null||!target.equals(DvripWhiteLight.opposite(expected)))return Change.NOT_SENT;
        return session(username,password,(s,network,sid,session)->{
            DvripLightingWire.Section section=DvripLightingWire.Section.EXTENDED;
            Object fresh=readConfig(s,network,sid,session,1,section);
            if(!expected.equals(DvripWhiteLight.mode(fresh)))return Change.NOT_SENT;
            byte[] request=DvripLightingWire.encodeWhiteWrite(sid,fresh,expected,target);
            check(network);
            // After any attempt to write, never retry, even if the answer is lost.
            try{
                sendPacket(s,request);
                JSONObject ack=checkedReply(readPacket(s,DvripLightingWire.WRITE_REPLY,2),sid,section);
                if(ack.optInt("Ret",-1)!=100)return Change.UNCERTAIN;
                Object observed=readConfig(s,network,sid,session,3,section);
                check(network);
                return target.equals(DvripWhiteLight.mode(observed))?Change.VERIFIED:Change.UNCERTAIN;
            }catch(Exception uncertain){return Change.UNCERTAIN;}
        });
    }
    PersonTracking.State personTracking(String user, String password, PersonTracking.State expected,
                                        PersonTracking.Action action) throws Exception {
        return session(user, password, (socket, network, sid, session) -> PersonTracking.run(new PersonTracking.Port() {
            @Override public Object read(int seq, DvripSmartField field) throws Exception {
                Object value = readConfig(socket, network, sid, session, seq, field.section);
                check(network);
                return value;
            }
            @Override public boolean write(int seq, DvripSmartField field, Object original, int before, int target) throws Exception {
                byte[] packet = DvripLightingWire.encodeSmartWrite(sid, seq, field, original, before, target);
                check(network);
                sendPacket(socket, packet);
                JSONObject reply = checkedReply(readPacket(socket, DvripLightingWire.WRITE_REPLY, seq),sid,field.section);
                return Integer.valueOf(100).equals(reply.opt("Ret"));
            }
        }, expected, action));
    }
    DvripSmartStatus inspectSmart(String username,String password)throws Exception{
        return session(username,password,(s,network,sid,session)->{
            Object track=readConfig(s,network,sid,session,1,DvripLightingWire.Section.TRACK);
            Object human=readConfig(s,network,sid,session,2,DvripLightingWire.Section.HUMAN);
            Object motion=readConfig(s,network,sid,session,3,DvripLightingWire.Section.MOTION);
            Object extended=readConfig(s,network,sid,session,4,DvripLightingWire.Section.EXTENDED);
            Object system=readAbilities(s,network,sid,5);
            check(network);return new DvripSmartStatus(track,human,motion,extended,system);
        });
    }
    private Object readAbilities(Socket s,Network network,int sid,int seq)throws Exception{
        check(network);
        sendPacket(s,DvripLightingWire.encodeAbility(sid,seq));
        DvripLightingWire.Frame frame=readPacket(s,DvripLightingWire.ABILITY_REPLY,seq);
        JSONObject reply=object(frame);
        if(frame.session!=sid||DvripLightingWire.session(reply.optString("SessionID",""))!=sid||!"SystemFunction".equals(reply.optString("Name","")))throw new IOException("Ability response mismatch");
        int ret=reply.optInt("Ret",-1);
        return ret==100||ret==515?reply.opt("SystemFunction"):null;
    }
    enum SirenResult { ACKNOWLEDGED, NOT_SENT, UNCERTAIN }
    SirenResult setSiren(String user,String password,boolean on)throws Exception{
        return session(user,password,(s,network,sid,session)->{
            if(!new DvripAlarmAbilities(readAbilities(s,network,sid,1)).siren)return SirenResult.NOT_SENT;
            byte[] request=DvripLightingWire.encodeSiren(sid,on);check(network);
            try{
                sendPacket(s,request);
                DvripLightingWire.Frame frame=readPacket(s,DvripLightingWire.SIREN_REPLY,2);
                JSONObject reply=object(frame);
                if(frame.session!=sid||DvripLightingWire.session(reply.optString("SessionID",""))!=sid||!"OPRemoteCtrl".equals(reply.optString("Name","")))return SirenResult.UNCERTAIN;
                int ret=reply.optInt("Ret",-1);
                return ret==100||ret==515?SirenResult.ACKNOWLEDGED:SirenResult.UNCERTAIN;
            }catch(Exception uncertain){return SirenResult.UNCERTAIN;}
        });
    }
    Change setSmart(String username,String password,DvripSmartField field,int expected,int target)throws Exception{
        if(field==DvripSmartField.TRACKING)return Change.NOT_SENT;
        if(field==null||!field.valid(expected)||!field.valid(target)||expected==target)return Change.NOT_SENT;
        return session(username,password,(s,network,sid,session)->{
            DvripLightingWire.Section section=field.section;
            int readSeq=1;
            if(field==DvripSmartField.HUMAN && target==0){
                Object track=readConfig(s,network,sid,session,1,DvripLightingWire.Section.TRACK);
                if(!Integer.valueOf(0).equals(DvripSmartField.TRACKING.read(track)))return Change.NOT_SENT;
                readSeq=2;
            }
            if(field.requiresAbility()){
                if(!field.allowedBy(new DvripAlarmAbilities(readAbilities(s,network,sid,1))))return Change.NOT_SENT;
                readSeq=2;
            }
            Object fresh=readConfig(s,network,sid,session,readSeq,section);
            if(!Integer.valueOf(expected).equals(field.read(fresh)))return Change.NOT_SENT;
            byte[] request=DvripLightingWire.encodeSmartWrite(sid,readSeq+1,field,fresh,expected,target);
            check(network);
            try{
                sendPacket(s,request);
                JSONObject ack=checkedReply(readPacket(s,DvripLightingWire.WRITE_REPLY,readSeq+1),sid,section);
                if(ack.optInt("Ret",-1)!=100)return Change.UNCERTAIN;
                Object observed=readConfig(s,network,sid,session,readSeq+2,section);
                check(network);
                return Integer.valueOf(target).equals(field.read(observed))?Change.VERIFIED:Change.UNCERTAIN;
            }catch(Exception uncertain){return Change.UNCERTAIN;}
        });
    }
    static final class ChannelUnavailable extends IOException { ChannelUnavailable(){super("Unconfirmed archive channel");} }
    private Integer readChannelCount(Socket s,Network network,int sid)throws Exception{
        check(network);sendPacket(s,DvripLightingWire.encodeSystemInfo(sid));
        DvripLightingWire.Frame frame=readPacket(s,DvripLightingWire.INFO_REPLY,1);
        JSONObject reply=object(frame);
        if(frame.session!=sid||DvripLightingWire.session(reply.optString("SessionID",""))!=sid||!"SystemInfo".equals(reply.optString("Name","")))
            throw new IOException("SystemInfo response mismatch");
        if(reply.optInt("Ret",-1)!=100&&reply.optInt("Ret",-1)!=515)return null;
        JSONObject info=reply.optJSONObject("SystemInfo");
        return info==null?null:ChannelPolicy.count(info.opt("VideoInChannel"),info.opt("DigChannel"));
    }
    enum DiagnosticGroup { SYSTEM, STORAGE, RECORD, IMAGE, SPEAKER, MIC, MIC_ALT, MOTION_TIMING, WHITE_LIGHT }
    Object inspectDiagnostic(String username,String password,DiagnosticGroup group)throws Exception{
        if(group==null||compatibilityMode||closed)throw new IOException("Invalid diagnostic request");
        return session(username,password,(s,network,sid,session)->{
            switch(group){
                case SYSTEM:case STORAGE:{
                    boolean storage=group==DiagnosticGroup.STORAGE;
                    String key=storage?"StorageInfo":"SystemInfo";
                    check(network);sendPacket(s,DvripLightingWire.encodeDiagnosticInfo(sid,storage));
                    DvripLightingWire.Frame frame=readPacket(s,DvripLightingWire.INFO_REPLY,1);
                    JSONObject reply=object(frame);
                    if(frame.session!=sid||DvripLightingWire.session(reply.optString("SessionID",""))!=sid||!key.equals(reply.optString("Name","")))
                        throw new IOException("Diagnostic reply mismatch");
                    int ret=reply.optInt("Ret",-1);
                    return ret==100||ret==515?reply.opt(key):null;
                }
                case RECORD:return readConfig(s,network,sid,session,1,DvripLightingWire.Section.RECORD);
                case IMAGE:return readConfig(s,network,sid,session,1,DvripLightingWire.Section.IMAGE);
                case SPEAKER:return readConfig(s,network,sid,session,1,DvripLightingWire.Section.SPEAKER);
                case MIC:return readConfig(s,network,sid,session,1,DvripLightingWire.Section.MIC);
                case MIC_ALT:return readConfig(s,network,sid,session,1,DvripLightingWire.Section.MIC_ALT);
                case MOTION_TIMING:return readConfig(s,network,sid,session,1,DvripLightingWire.Section.MOTION);
                case WHITE_LIGHT:return readConfig(s,network,sid,session,1,DvripLightingWire.Section.WHITE);
                default:throw new IOException("Unsupported group");
            }
        });
    }
    Integer channels(String username,String password)throws Exception{
        return session(username,password,(s,network,sid,session)->readChannelCount(s,network,sid));
    }
    DvripArchiveCatalog archive(String username,String password,java.time.LocalDate day)throws Exception{
        return archive(username,password,day,0);
    }
    DvripArchiveCatalog archive(String username,String password,java.time.LocalDate day,int channel)throws Exception{
        if(day==null||channel<0||channel>=64)throw new IOException("Invalid archive selection");
        return session(username,password,(s,network,sid,session)->{
            DvripArchiveCatalog result=new DvripArchiveCatalog(day);
            int sequence=0;
            if(channel!=0){
                if(!ChannelPolicy.permits(readChannelCount(s,network,sid),channel))throw new ChannelUnavailable();
                sequence=1;
            }
            for(java.time.LocalDate date:new java.time.LocalDate[]{day,day.minusDays(1)}){
                for(String codec:new String[]{"h264","h265"}){
                    try{
                        check(network);int seq=++sequence;
                        sendPacket(s,DvripLightingWire.encodeArchive(sid,seq,date,codec,channel));
                        DvripLightingWire.Frame frame=readPacket(s,DvripLightingWire.FILE_REPLY,seq);
                        JSONObject reply=object(frame);
                        if(frame.session!=sid||DvripLightingWire.session(reply.optString("SessionID",""))!=sid)
                            throw new IOException("Archive session mismatch");
                        String name=reply.optString("Name","");
                        int ret=reply.optInt("Ret",-1);
                        if(!"OPFileQuery".equals(name)&&!"FileList".equals(name)&&!(name.isEmpty()&&(ret==109||ret==119)))
                            throw new IOException("Archive reply mismatch");
                        result.accept(reply,date,codec);
                    }catch(Exception failure){result.incomplete();return result;}
                }
            }
            return result;
        });
    }
    enum PlaybackEnd { NATURAL_END, LIMIT, CONSUMER_STOP }
    interface ArchiveConsumer { boolean accept(byte[] payload)throws Exception; }
    private static byte[] playbackCommand(int sid,int sequence,int id,String session,String action,
        DvripArchiveCatalog.Entry entry,int channel,java.time.LocalDateTime from,java.time.LocalDateTime until)throws Exception{
        if(!"Claim".equals(action)&&!"Start".equals(action)&&!"Stop".equals(action))throw new IOException("Playback action denied");
        if(("Claim".equals(action)&&id!=ArchivePlaybackWire.CLAIM)||(!"Claim".equals(action)&&id!=ArchivePlaybackWire.CONTROL))
            throw new IOException("Playback command mismatch");
        JSONObject parameter=new JSONObject().put("PlayMode","ByName").put("FileName",entry.name).put("Channel",channel)
            .put("StreamType",0).put("Value",0).put("TransMode","TCP");
        JSONObject body=new JSONObject().put("Action",action).put("StartTime",DvripArchiveCatalog.wireTime(from))
            .put("EndTime",DvripArchiveCatalog.wireTime(until)).put("Parameter",parameter);
        JSONObject request=new JSONObject().put("Name","OPPlayBack").put("SessionID",session).put("OPPlayBack",body);
        return ArchivePlaybackWire.command(sid,sequence,id,request.toString());
    }
    private static void playbackAck(ArchivePlaybackWire.Frame frame,int sid,int id,int sequence)throws Exception{
        if(frame.getId()!=id||frame.getSequence()!=sequence)throw new IOException("Playback reply mismatch");
        byte[] body=frame.getPayload();int end=body.length;
        while(end>0&&(body[end-1]==0||body[end-1]==10||body[end-1]==13))end--;
        String text=java.nio.charset.StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(body,0,end)).toString();
        DvripLightingWire.validateJsonBounds(text);
        JSONTokener tokener=new JSONTokener(text);Object value=tokener.nextValue();
        if(!(value instanceof JSONObject)||tokener.nextClean()!=0)throw new IOException("Playback reply invalid");
        JSONObject reply=(JSONObject)value;
        if(reply.has("SessionID")&&DvripLightingWire.session(reply.optString("SessionID",""))!=sid)
            throw new IOException("Playback JSON session mismatch");
        if(reply.has("Name")&&!"OPPlayBack".equals(reply.optString("Name","")))throw new IOException("Playback reply name");
        if(reply.optInt("Ret",-1)!=100)throw new IOException("Playback rejected");
    }
    /** Experimental classic-only transport for a selected catalog entry. No file writes or automatic retries. */
    PlaybackEnd playArchive(String username,String password,DvripArchiveCatalog.Entry entry,int channel,
        java.time.LocalDateTime from,java.time.LocalDateTime until,ArchiveConsumer consumer)throws Exception{
        if(compatibilityMode||closed||entry==null||from==null||until==null||consumer==null||
            !ArchivePlaybackWire.validInterval(entry.name,channel,entry.begin,entry.end,new myicsee.core.ArchiveNavigation.Interval(from,until)))
            throw new IOException("Invalid or unsupported playback request");
        playbackMode=true;
        return session(username,password,(s,network,sid,session)->{
            int seq=1;
            if(channel!=0){
                if(!ChannelPolicy.permits(readChannelCount(s,network,sid),channel))throw new ChannelUnavailable();
                seq++;
            }
            s.setSoTimeout(8000);check(network);
            sendPacket(s,playbackCommand(sid,seq,ArchivePlaybackWire.CLAIM,session,"Claim",entry,channel,from,until));
            playbackAck(ArchivePlaybackWire.read(s.getInputStream(),sid),sid,ArchivePlaybackWire.CLAIM_REPLY,seq);
            check(network);int startSeq=seq+1;
            sendPacket(s,playbackCommand(sid,startSeq,ArchivePlaybackWire.CONTROL,session,"Start",entry,channel,from,until));
            playbackAck(ArchivePlaybackWire.read(s.getInputStream(),sid),sid,ArchivePlaybackWire.CONTROL_REPLY,startSeq);
            long bytes=0,deadline=SystemClock.elapsedRealtime()+60000L;
            PlaybackEnd completion=PlaybackEnd.LIMIT;
            for(int frames=0;frames<131072&&SystemClock.elapsedRealtime()<deadline;frames++){
                check(network);
                ArchivePlaybackWire.Frame frame=ArchivePlaybackWire.read(s.getInputStream(),sid);
                if(frame.getId()==ArchivePlaybackWire.END){
                    if(bytes==0)throw new IOException("Empty playback");
                    completion=PlaybackEnd.NATURAL_END;break;
                }
                if(frame.getId()!=ArchivePlaybackWire.MEDIA)throw new IOException("Unexpected playback frame");
                byte[] payload=frame.getPayload();
                if(payload.length==0)continue;
                if(payload.length>ArchivePlaybackWire.MAX_TOTAL-bytes)break;
                bytes+=payload.length;
                if(!consumer.accept(payload)){completion=PlaybackEnd.CONSUMER_STOP;break;}
            }
            // Normal completion only. On timeout, network failure or cancellation session finally closes the socket.
            check(network);
            try{sendPacket(s,playbackCommand(sid,startSeq+1,ArchivePlaybackWire.CONTROL,session,"Stop",entry,channel,from,until));}
            catch(IOException ignored){}
            return completion;
        });
    }
    interface AlarmListener {
        void ready();
        void event(Integer channel,String code,String status);
    }
    private static JSONObject alarmJson(AlarmWire.Frame frame,int sid)throws Exception{
        byte[] body=frame.getBody();int end=body.length;
        while(end>0&&(body[end-1]==0||body[end-1]==10||body[end-1]==13))end--;
        String text=java.nio.charset.StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(body,0,end)).toString();
        DvripLightingWire.validateJsonBounds(text);
        JSONTokener tokener=new JSONTokener(text);Object value=tokener.nextValue();
        if(!(value instanceof JSONObject)||tokener.nextClean()!=0)throw new IOException("Invalid alarm JSON");
        JSONObject reply=(JSONObject)value;
        if(reply.has("SessionID")&&DvripLightingWire.session(reply.optString("SessionID",""))!=sid)
            throw new IOException("Alarm session mismatch");
        return reply;
    }
    /** Dedicated foreground-only alarm subscription. Never changes the camera alarm configuration. */
    void monitorAlarms(String username,String password,AlarmListener listener)throws Exception{
        monitorAlarms(username,password,30,listener);
    }
    void monitorAlarms(String username,String password,int seconds,AlarmListener listener)throws Exception{
        if(seconds!=30&&seconds!=120&&seconds!=300)throw new IOException("Invalid observation duration");
        alarmDuration=seconds*1000L;
        if(closed||compatibilityMode||listener==null)throw new IOException("Alarm mode unavailable");
        alarmMode=true;
        session(username,password,(s,network,sid,session)->{
            s.setSoTimeout(1000);check(network);
            sendPacket(s,DvripLightingWire.encodeAlarm(sid,1,true));
            boolean subscribed=false;
            int seq=1,pending=1;
            long deadline=SystemClock.elapsedRealtime()+alarmDuration;
            long ackDeadline=SystemClock.elapsedRealtime()+5000L;
            long heartbeat=Long.MAX_VALUE;
            for(int frames=0;frames<8192&&SystemClock.elapsedRealtime()<deadline;frames++){
                check(network);
                long now=SystemClock.elapsedRealtime();
                if(pending!=0&&now>=ackDeadline)throw new IOException("Alarm acknowledgement timeout");
                if(subscribed&&pending==0&&now>=heartbeat){
                    pending=++seq;sendPacket(s,DvripLightingWire.encodeAlarm(sid,seq,false));
                    ackDeadline=SystemClock.elapsedRealtime()+5000L;
                }
                AlarmWire.Frame frame=AlarmWire.read(s.getInputStream(),sid);
                if(frame==null)continue;
                JSONObject reply=alarmJson(frame,sid);
                int id=frame.getId();
                if(id==AlarmWire.EVENT){
                    if(!subscribed||!"AlarmInfo".equals(reply.optString("Name","")))continue;
                    JSONObject body=reply.optJSONObject("AlarmInfo");
                    if(body==null)continue;
                    Object status=body.opt("Status"),channel=body.opt("Channel"),code=body.opt("Event");
                    if(!(status instanceof String))continue;
                    if(channel==JSONObject.NULL)channel=null;
                    if(code==JSONObject.NULL)code=null;
                    if(channel!=null&&!(channel instanceof Integer)&&!(channel instanceof Long))continue;
                    if(channel!=null&&(((Number)channel).longValue()<0||((Number)channel).longValue()>63))continue;
                    if(code!=null&&!(code instanceof String))continue;
                    listener.event(channel==null?null:((Number)channel).intValue(),(String)code,(String)status);
                    continue;
                }
                if(pending==0||id!=(subscribed?AlarmWire.HEARTBEAT_REPLY:AlarmWire.SUBSCRIBE_REPLY)||
                    (frame.getSequence()!=0&&frame.getSequence()!=pending))
                    throw new IOException("Unexpected alarm acknowledgement");
                int ret=reply.optInt("Ret",-1);
                if(ret!=100&&ret!=515)throw new IOException("Alarm subscription rejected");
                pending=0;heartbeat=SystemClock.elapsedRealtime()+5000L;
                if(!subscribed){subscribed=true;listener.ready();}
            }
            if(!subscribed)throw new IOException("Alarm subscription not acknowledged");
            return null;
        });
    }
    void controlPtz(String username,String password,XmPtzSession controller)throws Exception{
        if(closed||controller.closed())return;
        ptz=controller;
        session(username,password,(s,network,sid,session)->{
            check(network);
            // The socket timeout covers a single read. Also bound a stalled write or a trickling reply.
            Runnable actionDeadline=this::close;
            try{
                controller.connected(new XmPtzMove.Link(){
                    private int lastReply;
                    @Override public void checkNetwork()throws IOException{check(network);}
                    @Override public void send(int seq,OnvifMediaCodec.Direction direction)throws Exception{
                        lastReply=direction==null?seq:seq+1;
                        if(!main.postDelayed(actionDeadline,XmPtzMove.MAX_HOLD_MS+7000L))
                            throw new IOException("PTZ deadline unavailable");
                        sendPacket(s,DvripLightingWire.panSession(sid,seq,direction));
                    }
                    @Override public void stop(int seq,OnvifMediaCodec.Direction previous)throws Exception{
                        // A Stop can only go down the original connected socket, even if the UI has left.
                        sendPacket(s,DvripLightingWire.panStop(sid,seq,previous));
                    }
                    @Override public void acknowledge(int seq)throws Exception{
                        DvripLightingWire.Frame frame=readPacket(s,DvripLightingWire.PTZ_REPLY,seq);
                        DvripLightingWire.confirmPan(frame,object(frame),sid,seq);
                        if(seq==lastReply)main.removeCallbacks(actionDeadline);
                    }
                });
            }finally{main.removeCallbacks(actionDeadline);}
            return null;
        });
    }
    interface TalkListener { void recording(); }
    int talk(String username,String password,TalkListener listener)throws Exception{
        if(compatibilityMode||closed)throw new IOException("Talk requires a dedicated classic session");
        if(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)throw new IOException("Microphone permission unavailable");
        talkMode=true;
        return session(username,password,(s,network,sid,session)->{
            check(network);sendPacket(s,DvripTalkWire.control(sid,true));
            DvripLightingWire.Frame frame=readPacket(s,DvripTalkWire.CLAIM_REPLY,1);
            JSONObject ack=object(frame);int ret=ack.optInt("Ret",-1);
            if(frame.session!=sid||DvripLightingWire.session(ack.optString("SessionID",""))!=sid||!"OPTalk".equals(ack.optString("Name",""))||(ret!=100&&ret!=515))
                throw new IOException("Talk claim rejected");
            check(network);
            DvripTalkCapture current=new DvripTalkCapture(context);capture=current;
            TalkDrain drain=null;
            try{
                if(closed)throw new IOException("Talk cancelled");
                sendPacket(s,DvripTalkWire.control(sid,false));
                current.start();listener.recording();
                // The talk worker owns termination and joins the read side after socket close.
                drain=new TalkDrain(s,this::close);
                drain.start();
                long start=SystemClock.elapsedRealtime(),end=start+8000;
                int sent=0;
                while(!closed&&sent<DvripTalkWire.MAX_PACKETS&&SystemClock.elapsedRealtime()<end){
                    check(network);
                    short[] pcm=current.nextBlock(end);if(pcm==null)break;
                    try{
                        if(closed)break;
                        long delay=start+sent*40L-SystemClock.elapsedRealtime();
                        if(delay>0)Thread.sleep(delay);
                        check(network);if(SystemClock.elapsedRealtime()>=end)break;
                        if(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)break;
                        sendPacket(s,DvripTalkWire.audio(sid,sent,pcm));sent++;
                    }finally{java.util.Arrays.fill(pcm,(short)0);}
                }
                return sent;
            }finally{
                try{current.close();}finally{
                    capture=null;
                    if(drain!=null)drain.close();
                }
            }
        });
    }
    @Override public synchronized void close(){
        closed=true;DvripTalkCapture mic=capture;if(mic!=null)mic.close();if(socket!=null){try{socket.close();}catch(IOException ignored){}socket=null;}
    }
}
