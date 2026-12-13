package myicsee.app.camera;

import android.content.Context;
import android.net.Network;
import android.os.*;
import myicsee.core.DvripAttemptGuard;
import org.json.*;
import java.io.*;
import java.net.*;
import java.util.Locale;

/** Explicit authenticated diagnostic and one narrow white LED change; fixed local port. */
final class DvripLightingClient implements AutoCloseable {
    private static final DvripAttemptGuard GUARD=new DvripAttemptGuard(SystemClock::elapsedRealtime);
    static final class LoginDenied extends IOException {
        final int code;
        LoginDenied(int code){super("DVRIP login denied");this.code=code;}
    }
    static final class Cooldown extends IOException { Cooldown(){super("DVRIP retry cooldown");} }
    private static final class Attempt { Integer code; }
    private final Context context;private final CameraProfile camera;
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile boolean closed;private Socket socket;
    DvripLightingClient(Context context,CameraProfile camera){this.context=context.getApplicationContext();this.camera=camera;}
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
    private static DvripLightingWire.Frame exchange(Socket s,int session,int seq,int command,int reply,JSONObject payload)throws Exception{
        s.getOutputStream().write(DvripLightingWire.encode(session,seq,command,payload.toString()));
        s.getOutputStream().flush();return DvripLightingWire.read(s.getInputStream(),reply,seq);
    }
    private interface SessionTask<T>{ T run(Socket socket,Network network,int sid,String session)throws Exception; }
    private <T> T session(String username,String password,SessionTask<T> task)throws Exception{
        if(!GUARD.begin(camera.host()))throw new Cooldown();
        Attempt attempt=new Attempt();
        try{return sessionOnce(username,password,task,attempt);}
        finally{GUARD.finish(camera.host(),attempt.code);}
    }
    private <T> T sessionOnce(String username,String password,SessionTask<T> task,Attempt attempt)throws Exception{
        if(!OnvifMediaCodec.credential(username)||username.isEmpty()||!OnvifMediaCodec.credential(password))
            throw new IOException("Invalid credentials");
        Network network=CameraReachability.network(context,camera);if(network==null)throw new IOException("No LAN");
        Socket s=network.getSocketFactory().createSocket();own(s);
        Runnable deadline=this::close;main.postDelayed(deadline,12000);
        try{
            check(network);s.connect(new InetSocketAddress(InetAddress.getByName(camera.host()),34567),2500);
            s.setSoTimeout(2500);check(network);
            JSONObject login=new JSONObject().put("EncryptType","MD5").put("LoginType","DVRIP-Web")
                .put("UserName",username).put("PassWord",DvripLightingWire.sofia(password));
            DvripLightingWire.Frame first=exchange(s,0,0,DvripLightingWire.LOGIN,DvripLightingWire.LOGIN_REPLY,login);
            JSONObject response=object(first);
            int ret=response.optInt("Ret",-1);
            if(ret!=100){attempt.code=ret;throw new LoginDenied(ret);}
            int sid=DvripLightingWire.session(response.optString("SessionID",""));
            if(first.session!=0&&first.session!=sid)throw new IOException("Session mismatch");
            attempt.code=100;
            String session=String.format(Locale.ROOT,"0x%08x",sid);
            return task.run(s,network,sid,session);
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
        return reply.optInt("Ret",-1)==100?reply.opt(section.key):null;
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
                s.getOutputStream().write(request);s.getOutputStream().flush();
                JSONObject ack=checkedReply(DvripLightingWire.read(s.getInputStream(),DvripLightingWire.WRITE_REPLY,2),sid,section);
                if(ack.optInt("Ret",-1)!=100)return Change.UNCERTAIN;
                Object observed=readConfig(s,network,sid,session,3,section);
                check(network);
                return target.equals(DvripWhiteLight.mode(observed))?Change.VERIFIED:Change.UNCERTAIN;
            }catch(Exception uncertain){return Change.UNCERTAIN;}
        });
    }
    DvripSmartStatus inspectSmart(String username,String password)throws Exception{
        return session(username,password,(s,network,sid,session)->{
            Object track=readConfig(s,network,sid,session,1,DvripLightingWire.Section.TRACK);
            Object human=readConfig(s,network,sid,session,2,DvripLightingWire.Section.HUMAN);
            Object motion=readConfig(s,network,sid,session,3,DvripLightingWire.Section.MOTION);
            check(network);return new DvripSmartStatus(track,human,motion);
        });
    }
    Change setTracking(String username,String password,int expected,int target)throws Exception{
        return setSmart(username,password,DvripSmartField.TRACKING,expected,target);
    }
    Change setSmart(String username,String password,DvripSmartField field,int expected,int target)throws Exception{
        if(field==null||!field.valid(expected)||!field.valid(target)||expected==target)return Change.NOT_SENT;
        return session(username,password,(s,network,sid,session)->{
            DvripLightingWire.Section section=field.section;
            Object fresh=readConfig(s,network,sid,session,1,section);
            if(!Integer.valueOf(expected).equals(field.read(fresh)))return Change.NOT_SENT;
            byte[] request=DvripLightingWire.encodeSmartWrite(sid,field,fresh,expected,target);
            check(network);
            try{
                s.getOutputStream().write(request);s.getOutputStream().flush();
                JSONObject ack=checkedReply(DvripLightingWire.read(s.getInputStream(),DvripLightingWire.WRITE_REPLY,2),sid,section);
                if(ack.optInt("Ret",-1)!=100)return Change.UNCERTAIN;
                Object observed=readConfig(s,network,sid,session,3,section);
                check(network);
                return Integer.valueOf(target).equals(field.read(observed))?Change.VERIFIED:Change.UNCERTAIN;
            }catch(Exception uncertain){return Change.UNCERTAIN;}
        });
    }
    @Override public synchronized void close(){
        closed=true;if(socket!=null){try{socket.close();}catch(IOException ignored){}socket=null;}
    }
}
