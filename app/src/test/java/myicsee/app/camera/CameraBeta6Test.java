package myicsee.app.camera;

import java.io.*;
import java.net.InetAddress;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;
import org.junit.Test;
import static myicsee.app.camera.OnvifMediaCodec.*;
import static org.junit.Assert.*;

/** Offline contracts of control, discovery and service selection. */
public class CameraBeta6Test {
    private static final String HOST="192.168.8.22";

    private byte[] soap(String inner){
        return ("<s:Envelope xmlns:s=\""+SOAP+"\" xmlns:d=\""+DEVICE+"\" xmlns:p=\""+PTZ+
            "\" xmlns:t=\""+TT+"\"><s:Body>"+inner+"</s:Body></s:Envelope>").getBytes(StandardCharsets.UTF_8);
    }

    private String service(String endpoint){
        return "<d:Service><d:Namespace>"+MEDIA+"</d:Namespace><d:XAddr>"+endpoint+"</d:XAddr></d:Service>";
    }

    @Test public void onlyLocalPlaceholderCanBeCorrected()throws Exception{
        for(String placeholder:List.of("localhost","0.0.0.0",HOST)){
            byte[] services=soap("<d:GetServicesResponse>"+service("http://"+placeholder+":8899/onvif/media")+"</d:GetServicesResponse>");
            assertEquals("http://"+HOST+":8899/onvif/media",serviceEndpoint(services,HOST,MEDIA));
            assertThrows(OnvifFailure.Unsupported.class,()->serviceEndpoint(services,HOST,PTZ));
        }
        for(String endpoint:List.of("http://192.168.8.44/m","http://localhost.example/m","http://u@0.0.0.0/m",
                "http://0.0.0.0/m?key=1","http://0.0.0.0/../m","https://camera.local/m")){
            byte[] services=soap("<d:GetServicesResponse>"+service(endpoint)+"</d:GetServicesResponse>");
            assertThrows(IOException.class,()->serviceEndpoint(services,HOST,MEDIA));
        }
        byte[] ambiguous=soap("<d:GetServicesResponse>"+service("http://"+HOST+"/a")+service("http://"+HOST+"/b")+"</d:GetServicesResponse>");
        assertThrows(IOException.class,()->serviceEndpoint(ambiguous,HOST,MEDIA));
    }

    @Test public void profileMatchNeverCrossesLensOrGuessesBetweenConfigurations(){
        Profile sub=new Profile("sub","Sub","H264",320,240,"","first");
        Profile main=new Profile("main","Main","H265",1920,1080,"motor","first");
        Profile other=new Profile("other","Wide","H264",640,480,"other","second");
        Profile conflict=new Profile("conflict","Unknown","H265",640,480,"other","first");
        assertSame(main,controlProfile(List.of(sub,other,main),"sub"));
        assertSame(other,controlProfile(List.of(sub,other,main),"other"));
        assertNull(controlProfile(List.of(sub,other),"sub"));
        assertNull(controlProfile(List.of(sub,main,conflict),"sub"));
        assertNull(controlProfile(List.of(sub,main),"missing"));
    }

    @Test public void pulseUsesOnlyAdvertisedSpacesAndAllowedTimeout()throws Exception{
        String range="<t:Min>-1</t:Min><t:Max>1</t:Max>";
        String options="<p:GetConfigurationOptionsResponse><p:PTZConfigurationOptions><t:Spaces>"+
            "<t:ContinuousPanTiltVelocitySpace><t:URI>"+VELOCITY+"</t:URI><t:XRange>"+range+"</t:XRange><t:YRange>"+range+
            "</t:YRange></t:ContinuousPanTiltVelocitySpace></t:Spaces><t:PTZTimeout><t:Min>PT0.2S</t:Min><t:Max>PT5S</t:Max>"+
            "</t:PTZTimeout></p:PTZConfigurationOptions></p:GetConfigurationOptionsResponse>";
        assertTrue(pulseSupported(soap(options)));
        assertTrue(pulseSupported(soap(options.replace("t:URI","t:SpaceURI").replace("XRange","Xrange").replace("YRange","Yrange"))));
        assertThrows(IOException.class,()->pulseSupported(soap(options.replace("<t:URI>","<t:SpaceURI>other</t:SpaceURI><t:URI>"))));
        assertFalse(pulseSupported(soap(options.replace("PT0.2S","PT2S"))));
        assertFalse(pulseSupported(soap(options.replace(VELOCITY,GENERIC))));
        assertFalse(pulseSupported(soap(options.replace("-1","-0.1"))));
        assertFalse(relativeSupported(soap(options),Step.PULSE));
        assertThrows(IOException.class,()->request(Operation.PULSE,"main","","",null,Direction.UP,Step.SMALL));
        for(Direction direction:Direction.values()){
            String body=new String(request(Operation.PULSE,"main","","",null,direction,Step.PULSE),StandardCharsets.UTF_8);
            assertTrue(body.contains("<tptz:Timeout>PT1S</tptz:Timeout>"));
            assertFalse(body.contains("UsernameToken"));
            assertTrue(body.contains(switch(direction){
                case UP -> "x=\"0.0\" y=\"0.4\"";
                case DOWN -> "x=\"0.0\" y=\"-0.4\"";
                case LEFT -> "x=\"-0.4\" y=\"0.0\"";
                case RIGHT -> "x=\"0.4\" y=\"0.0\"";
            }));
        }
    }

    @Test public void stopIsIndependentOfReplyAndNeverRepeated()throws Exception{
        AtomicInteger stops=new AtomicInteger();
        CountDownLatch sent=new CountDownLatch(1);
        PtzPulse task=new PtzPulse(()->{stops.incrementAndGet();sent.countDown();});
        task.sent();
        assertTrue(sent.await(2,TimeUnit.SECONDS));
        task.cancelWait();
        task.await();
        assertEquals(1,stops.get());
        PtzPulse noAccess=new PtzPulse(stops::incrementAndGet);
        noAccess.denied();noAccess.sent();noAccess.await();
        assertEquals(1,stops.get());
        PtzPulse closed=new PtzPulse(stops::incrementAndGet);
        closed.cancelWait();closed.sent();closed.await();
        assertEquals(2,stops.get());
    }

    @Test public void paddedXmFramesMustStillMatchTheirSource()throws Exception{
        byte[] body="{\"Ret\":100,\"NetCommon\":{\"HostIP\":\"1608A8C0\"}}".getBytes(StandardCharsets.UTF_8);
        ByteBuffer buffer=ByteBuffer.allocate(20+body.length+2).order(ByteOrder.LITTLE_ENDIAN);
        buffer.put((byte)255).position(14);
        byte[] packet=buffer.putShort((short)1531).putInt(body.length).put(body).array();
        InetAddress peer=ConnectLan.parsePrivateV4(HOST);
        assertTrue(XmDiscovery.matches(packet,packet.length,peer));
        assertFalse(XmDiscovery.matches(packet,packet.length,ConnectLan.parsePrivateV4("192.168.8.21")));
        packet[packet.length-1]=1;
        assertFalse(XmDiscovery.matches(packet,packet.length,peer));
    }

    private JSONObject action(int sequence,Direction direction)throws Exception{
        byte[] raw=DvripLightingWire.pan(27,sequence,direction);
        ByteBuffer data=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(27,data.getInt(4));
        assertEquals(sequence,data.getInt(8));
        assertEquals(1400,data.getShort(14));
        assertEquals(raw.length-20,data.getInt(16));
        return new JSONObject(new String(raw,20,raw.length-22,StandardCharsets.UTF_8)).getJSONObject("OPPTZControl");
    }

    @Test public void xmActionsRestrictedToFirstChannelAndOneStop()throws Exception{
        for(Direction direction:Direction.values()){
            JSONObject move=action(1,direction);
            assertTrue(move.getString("Command").equalsIgnoreCase("Direction"+direction.name()));
            JSONObject args=move.getJSONObject("Parameter");
            assertEquals(0,args.getInt("Channel"));
            assertEquals(65535,args.getInt("Preset"));
            assertThrows(IOException.class,()->action(2,direction));
        }
        assertEquals(-1,action(1,null).getJSONObject("Parameter").getInt("Preset"));
        assertEquals(-1,action(2,null).getJSONObject("Parameter").getInt("Preset"));
        assertThrows(IOException.class,()->action(3,null));
        assertThrows(IOException.class,()->DvripLightingWire.pan(0,1,Direction.LEFT));
    }

    @Test public void xmStopPrecedesAnyResponseEvenWhenPanelCloses()throws Exception{
        List<String> operations=new ArrayList<>();
        XmPtzMove move=new XmPtzMove(Direction.LEFT);
        XmPtzMove.Link link=new XmPtzMove.Link(){
            public void send(int n,Direction d){operations.add(n+":"+d);if(d!=null)move.cancel();}
            public void acknowledge(int n)throws IOException{operations.add("ack"+n);throw new IOException();}
        };
        assertThrows(IOException.class,()->move.execute(link));
        assertEquals(List.of("1:LEFT","2:null","ack1"),operations);
        XmPtzMove cancelled=new XmPtzMove(Direction.LEFT);
        cancelled.cancel();
        assertThrows(IOException.class,()->cancelled.execute(link));
        assertEquals(3,operations.size());
    }
}
