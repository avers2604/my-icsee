package myicsee.app.camera;

import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.charset.*;
import java.security.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;

/** Strict bounded ONVIF Media1 and typed PTZ SOAP codec. */
final class OnvifMediaCodec {
    static final int MAX_XML=65536;
    static final String SOAP=OnvifDiscoveryCodec.SOAP, DEVICE="http://www.onvif.org/ver10/device/wsdl",
        MEDIA="http://www.onvif.org/ver10/media/wsdl", TT="http://www.onvif.org/ver10/schema";
    private static final String WSSE="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd",
        WSU="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd";
    static final String PTZ="http://www.onvif.org/ver20/ptz/wsdl";
    static final String GENERIC="http://www.onvif.org/ver10/tptz/PanTiltSpaces/TranslationGenericSpace";
    enum Operation {CAPABILITIES,PROFILES,STREAM,SNAPSHOT,PTZ_CAPABILITIES,OPTIONS,PRESETS,GOTO,RELATIVE,STOP}
    enum Direction {LEFT,RIGHT,UP,DOWN}
    enum Step {SMALL(0.05),MEDIUM(0.10),LARGE(0.20);final double value;Step(double value){this.value=value;}}
    static String action(Operation op){
        switch(op){
            case CAPABILITIES:case PTZ_CAPABILITIES:return DEVICE+"/GetCapabilities";
            case PROFILES:return MEDIA+"/GetProfiles";case STREAM:return MEDIA+"/GetStreamUri";case SNAPSHOT:return MEDIA+"/GetSnapshotUri";
            case OPTIONS:return PTZ+"/GetConfigurationOptions";case PRESETS:return PTZ+"/GetPresets";
            case GOTO:return PTZ+"/GotoPreset";case RELATIVE:return PTZ+"/RelativeMove";case STOP:return PTZ+"/Stop";
            default:throw new IllegalArgumentException("Unknown operation");
        }
    }
    static String esc(String s){return s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&apos;");}
    static boolean credential(String s){return s!=null&&s.length()<=128&&!s.matches("(?s).*[\\p{C}\\p{Zl}\\p{Zp}].*");}
    static boolean token(String s){return s!=null&&!s.isEmpty()&&s.length()<=128&&credential(s);}
    static String digest(byte[] nonce,String created,String password)throws Exception{
        MessageDigest sha=MessageDigest.getInstance("SHA-1");
        sha.update(nonce);sha.update(created.getBytes(StandardCharsets.UTF_8));sha.update(password.getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(sha.digest());
    }
    static byte[] request(Operation op,String profile,String user,String password)throws Exception{
        return request(op,profile,user,password,null,null,null);
    }
    static byte[] request(Operation op,String profile,String user,String password,String preset,Direction direction,Step step)throws Exception{
        if(!credential(user)||!credential(password)||(user.isEmpty()&&!password.isEmpty()))throw new IOException("Invalid credentials");
        String body;
        switch(op){
            case CAPABILITIES:body="<tds:GetCapabilities><tds:Category>Media</tds:Category></tds:GetCapabilities>";break;
            case PROFILES:body="<trt:GetProfiles/>";break;
            case PTZ_CAPABILITIES:body="<tds:GetCapabilities><tds:Category>PTZ</tds:Category></tds:GetCapabilities>";break;
            case OPTIONS:
                if(!token(profile))throw new IOException("Invalid configuration");
                body="<tptz:GetConfigurationOptions><tptz:ConfigurationToken>"+esc(profile)+"</tptz:ConfigurationToken></tptz:GetConfigurationOptions>";break;
            case PRESETS:case GOTO:case RELATIVE:case STOP:
                if(!token(profile))throw new IOException("Invalid profile");
                String field="<tptz:ProfileToken>"+esc(profile)+"</tptz:ProfileToken>";
                if(op==Operation.PRESETS)body="<tptz:GetPresets>"+field+"</tptz:GetPresets>";
                else if(op==Operation.GOTO){
                    if(!token(preset))throw new IOException("Invalid preset");
                    body="<tptz:GotoPreset>"+field+"<tptz:PresetToken>"+esc(preset)+"</tptz:PresetToken></tptz:GotoPreset>";
                }else if(op==Operation.STOP)body="<tptz:Stop>"+field+"<tptz:PanTilt>true</tptz:PanTilt><tptz:Zoom>true</tptz:Zoom></tptz:Stop>";
                else{
                    if(direction==null||step==null)throw new IOException("Invalid move");
                    double x=direction==Direction.LEFT?-step.value:direction==Direction.RIGHT?step.value:0;
                    double y=direction==Direction.DOWN?-step.value:direction==Direction.UP?step.value:0;
                    body="<tptz:RelativeMove>"+field+"<tptz:Translation><tt:PanTilt x=\""+x+"\" y=\""+y+"\" space=\""+GENERIC+"\"/></tptz:Translation></tptz:RelativeMove>";
                }break;
            case SNAPSHOT:
                if(!token(profile))throw new IOException("Invalid profile");
                body="<trt:GetSnapshotUri><trt:ProfileToken>"+esc(profile)+"</trt:ProfileToken></trt:GetSnapshotUri>";break;
            case STREAM:
                if(!token(profile))throw new IOException("Invalid profile");
                body="<trt:GetStreamUri><trt:StreamSetup><tt:Stream>RTP-Unicast</tt:Stream><tt:Transport><tt:Protocol>RTSP</tt:Protocol></tt:Transport></trt:StreamSetup><trt:ProfileToken>"+esc(profile)+"</trt:ProfileToken></trt:GetStreamUri>";break;
            default:throw new IOException("Unsupported operation");
        }
        String header="";
        if(!user.isEmpty()){
            byte[] nonce=new byte[16];new SecureRandom().nextBytes(nonce);
            String created=Instant.now().truncatedTo(ChronoUnit.SECONDS).toString();
            header="<wsse:Security s:mustUnderstand=\"1\"><wsse:UsernameToken><wsse:Username>"+esc(user)+
                "</wsse:Username><wsse:Password Type=\"http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordDigest\">"+
                digest(nonce,created,password)+"</wsse:Password><wsse:Nonce EncodingType=\"http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-soap-message-security-1.0#Base64Binary\">"+
                Base64.getEncoder().encodeToString(nonce)+"</wsse:Nonce><wsu:Created>"+created+"</wsu:Created></wsse:UsernameToken></wsse:Security>";
        }
        return ("<?xml version=\"1.0\" encoding=\"UTF-8\"?><s:Envelope xmlns:s=\""+SOAP+"\" xmlns:tds=\""+DEVICE+
            "\" xmlns:trt=\""+MEDIA+"\" xmlns:tptz=\""+PTZ+"\" xmlns:tt=\""+TT+"\" xmlns:wsse=\""+WSSE+"\" xmlns:wsu=\""+WSU+
            "\"><s:Header>"+header+"</s:Header><s:Body>"+body+"</s:Body></s:Envelope>").getBytes(StandardCharsets.UTF_8);
    }
    private static final class Node {
        final String ns,name,token;final List<Node> children=new ArrayList<>();final StringBuilder text=new StringBuilder();
        Node(String ns,String name,String token){this.ns=ns;this.name=name;this.token=token;}
        Node child(String ns,String name)throws IOException{
            Node found=null;
            for(Node child:children)if(ns.equals(child.ns)&&name.equals(child.name)){
                if(found!=null)throw new IOException("Duplicate element");found=child;
            }
            return found;
        }
        String value(){return children.isEmpty()?text.toString().trim():"";}
    }
    private static Node response(byte[] bytes,String ns,String name)throws Exception{
        if(bytes==null||bytes.length==0||bytes.length>MAX_XML)throw new IOException("XML bounds");
        String xml=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        if(xml.contains("<!")||xml.indexOf('\u0000')>=0)throw new IOException("XML declaration denied");
        SAXParserFactory factory=SAXParserFactory.newInstance();factory.setNamespaceAware(true);
        XMLReader reader=factory.newSAXParser().getXMLReader();
        final Node[] root={null};final Deque<Node> stack=new ArrayDeque<>();final int[] count={0};
        DefaultHandler handler=new DefaultHandler(){
            @Override public void startElement(String uri,String local,String q,Attributes attrs)throws SAXException{
                if(++count[0]>1024||stack.size()>=24||attrs.getLength()>32)throw new SAXException("XML bounds");
                Node node=new Node(uri,local,attrs.getValue("","token"));
                if(stack.isEmpty()){if(root[0]!=null)throw new SAXException("Root");root[0]=node;}else stack.peek().children.add(node);
                stack.push(node);
            }
            @Override public void characters(char[] ch,int start,int length)throws SAXException{
                if(stack.isEmpty())return;Node node=stack.peek();
                if(node.text.length()+length>4096)throw new SAXException("Text bounds");
                node.text.append(ch,start,length);
            }
            @Override public void endElement(String uri,String local,String q){stack.pop();}
            @Override public void error(SAXParseException e)throws SAXException{throw e;}
            @Override public void fatalError(SAXParseException e)throws SAXException{throw e;}
        };
        reader.setContentHandler(handler);reader.setErrorHandler(handler);
        reader.setEntityResolver((publicId,systemId)->{throw new SAXException("External entity denied");});
        reader.parse(new InputSource(new StringReader(xml)));
        Node envelope=root[0];
        if(envelope==null||!SOAP.equals(envelope.ns)||!"Envelope".equals(envelope.name))throw new IOException("Not SOAP");
        Node body=envelope.child(SOAP,"Body");
        if(body==null||body.children.size()!=1)throw new IOException("Invalid SOAP body");
        Node fault=body.child(SOAP,"Fault");
        if(fault!=null){
            Node code=fault.child(SOAP,"Code");
            for(int i=0;code!=null&&i<4;i++){
                String reason=value(code,SOAP,"Value");
                if(reason.matches("([A-Za-z0-9_.-]+:)?(NotAuthorized|FailedAuthentication|InvalidSecurity)"))
                    throw new CameraAccessDenied();
                code=code.child(SOAP,"Subcode");
            }
            throw new IOException("SOAP fault");
        }
        Node result=body.child(ns,name);if(result==null)throw new IOException("SOAP fault or wrong response");return result;
    }
    static void checkAccessFault(byte[] bytes)throws CameraAccessDenied{
        try{response(bytes,SOAP,"Fault");}
        catch(CameraAccessDenied rejected){throw rejected;}
        catch(Exception ignored){/* All other HTTP 500 responses remain failures. */}
    }
    private static Node required(Node node,String ns,String name)throws IOException{
        Node found=node.child(ns,name);if(found==null)throw new IOException("Missing response element");return found;
    }
    static String mediaEndpoint(byte[] bytes,String host)throws Exception{
        Node caps=required(response(bytes,DEVICE,"GetCapabilitiesResponse"),DEVICE,"Capabilities");
        Node media=required(caps,TT,"Media");
        String endpoint=OnvifDiscoveryCodec.endpoint(required(media,TT,"XAddr").value(),ConnectLan.parsePrivateV4(host));
        if(endpoint==null)throw new IOException("Media endpoint denied");
        return endpoint;
    }
    static final class Profile {
        final String token,name,encoding,ptzConfig,sourceToken;final int width,height;
        Profile(String token,String name,String encoding,int width,int height,String ptzConfig){this(token,name,encoding,width,height,ptzConfig,"");}
        Profile(String token,String name,String encoding,int width,int height,String ptzConfig,String sourceToken){this.token=token;this.name=name;this.encoding=encoding;this.width=width;this.height=height;this.ptzConfig=ptzConfig;this.sourceToken=sourceToken;}
        long pixels(){return width>0&&height>0?(long)width*height:Long.MAX_VALUE;}
    }
    private static String value(Node node,String ns,String name)throws IOException{
        Node child=node.child(ns,name);return child==null?"":child.value();
    }
    private static int dimension(String s){try{int n=Integer.parseInt(s);return n>0&&n<=8192?n:0;}catch(Exception invalid){return 0;}}
    static List<Profile> profiles(byte[] bytes)throws Exception{
        Node body=response(bytes,MEDIA,"GetProfilesResponse");List<Profile> result=new ArrayList<>();Set<String> seen=new HashSet<>();
        for(Node p:body.children){
            if(!MEDIA.equals(p.ns)||!"Profiles".equals(p.name)||!token(p.token)||!seen.add(p.token))continue;
            Node encoder=p.child(TT,"VideoEncoderConfiguration");if(encoder==null)continue;
            String name=value(p,TT,"Name"),encoding=value(encoder,TT,"Encoding");
            if(name.isEmpty()||name.length()>80||!credential(name))name="Profile "+(result.size()+1);
            if(!Arrays.asList("H264","H265","JPEG","MPEG4").contains(encoding))encoding="?";
            Node resolution=encoder.child(TT,"Resolution"),ptz=p.child(TT,"PTZConfiguration");
            Node videoSource=p.child(TT,"VideoSourceConfiguration");
            String source=videoSource==null?"":value(videoSource,TT,"SourceToken");
            result.add(new Profile(p.token,name,encoding,resolution==null?0:dimension(value(resolution,TT,"Width")),
                resolution==null?0:dimension(value(resolution,TT,"Height")),ptz!=null&&token(ptz.token)?ptz.token:"",token(source)?source:""));
            if(result.size()>=16)break;
        }
        result.sort(Comparator.comparing((Profile p)->!"H264".equals(p.encoding)).thenComparingLong(Profile::pixels));
        return result;
    }
    static String ptzEndpoint(byte[] bytes,String host)throws Exception{
        Node caps=required(response(bytes,DEVICE,"GetCapabilitiesResponse"),DEVICE,"Capabilities");
        Node ptz=required(caps,TT,"PTZ");
        String endpoint=OnvifDiscoveryCodec.endpoint(required(ptz,TT,"XAddr").value(),ConnectLan.parsePrivateV4(host));
        if(endpoint==null)throw new IOException("PTZ endpoint denied");return endpoint;
    }
    private static boolean range(Node node,double value)throws IOException{
        try{
            double min=Double.parseDouble(required(node,TT,"Min").value()),max=Double.parseDouble(required(node,TT,"Max").value());
            return Double.isFinite(min)&&Double.isFinite(max)&&min<=value&&max>=value;
        }catch(NumberFormatException invalid){return false;}
    }
    static boolean relativeSupported(byte[] bytes,Step step)throws Exception{
        Node options=required(response(bytes,PTZ,"GetConfigurationOptionsResponse"),PTZ,"PTZConfigurationOptions");
        Node spaces=required(options,TT,"Spaces");
        for(Node space:spaces.children){
            if(!TT.equals(space.ns)||!"RelativePanTiltTranslationSpace".equals(space.name)||!GENERIC.equals(value(space,TT,"URI")))continue;
            Node x=required(space,TT,"XRange"),y=required(space,TT,"YRange");
            if(range(x,-step.value)&&range(x,step.value)&&range(y,-step.value)&&range(y,step.value))return true;
        }
        return false;
    }
    static final class Preset {
        final String token,name;Preset(String token,String name){this.token=token;this.name=name;}
    }
    static List<Preset> presets(byte[] bytes)throws Exception{
        Node result=response(bytes,PTZ,"GetPresetsResponse");List<Preset> list=new ArrayList<>();Set<String> seen=new HashSet<>();
        for(Node p:result.children){
            if(!PTZ.equals(p.ns)||!"Preset".equals(p.name)||!token(p.token)||!seen.add(p.token))continue;
            String name=value(p,TT,"Name");if(!token(name)||name.length()>80)name="Preset "+(list.size()+1);
            list.add(new Preset(p.token,name));if(list.size()>=32)break;
        }
        return list;
    }
    static void acknowledged(byte[] bytes,Operation op)throws Exception{
        if(op!=Operation.RELATIVE&&op!=Operation.GOTO&&op!=Operation.STOP)throw new IOException("Invalid response type");
        response(bytes,PTZ,op==Operation.RELATIVE?"RelativeMoveResponse":op==Operation.GOTO?"GotoPresetResponse":"StopResponse");
    }
    static String snapshot(byte[] bytes,String mediaEndpoint)throws Exception{
        Node media=required(response(bytes,MEDIA,"GetSnapshotUriResponse"),MEDIA,"MediaUri");
        String uri=myicsee.core.SnapshotPolicy.endpoint(required(media,TT,"Uri").value(),mediaEndpoint);
        if(uri==null)throw new IOException("Snapshot endpoint denied");
        return uri;
    }
    static String stream(byte[] bytes,String host)throws Exception{
        Node media=required(response(bytes,MEDIA,"GetStreamUriResponse"),MEDIA,"MediaUri");
        String uri=required(media,TT,"Uri").value();
        if(uri.length()>512||!CameraProfile.validEndpoint(uri)||!host.equals(URI.create(uri).getHost()))throw new IOException("Stream endpoint denied");
        return uri;
    }
}
