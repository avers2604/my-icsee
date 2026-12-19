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
    static final String VELOCITY="http://www.onvif.org/ver10/tptz/PanTiltSpaces/VelocityGenericSpace";
    enum Operation {SERVICES,CAPABILITIES,PROFILES,STREAM,SNAPSHOT,PTZ_CAPABILITIES,OPTIONS,PRESETS,GOTO,RELATIVE,PULSE,HOLD,STOP;
        boolean continuous(){return this==PULSE||this==HOLD;}
    }
    enum Direction {LEFT,RIGHT,UP,DOWN}
    enum Step {SMALL(0.05),MEDIUM(0.10),LARGE(0.20),PULSE(0.40);final double value;Step(double value){this.value=value;}}
    static String action(Operation op){
        switch(op){
            case SERVICES:return DEVICE+"/GetServices";
            case PULSE:case HOLD:return PTZ+"/ContinuousMove";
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
            case SERVICES:body="<tds:GetServices><tds:IncludeCapability>false</tds:IncludeCapability></tds:GetServices>";break;
            case CAPABILITIES:body="<tds:GetCapabilities><tds:Category>Media</tds:Category></tds:GetCapabilities>";break;
            case PROFILES:body="<trt:GetProfiles/>";break;
            case PTZ_CAPABILITIES:body="<tds:GetCapabilities><tds:Category>PTZ</tds:Category></tds:GetCapabilities>";break;
            case OPTIONS:
                if(!token(profile))throw new IOException("Invalid configuration");
                body="<tptz:GetConfigurationOptions><tptz:ConfigurationToken>"+esc(profile)+"</tptz:ConfigurationToken></tptz:GetConfigurationOptions>";break;
            case PRESETS:case GOTO:case RELATIVE:case PULSE:case HOLD:case STOP:
                if(!token(profile))throw new IOException("Invalid profile");
                String field="<tptz:ProfileToken>"+esc(profile)+"</tptz:ProfileToken>";
                if(op==Operation.PRESETS)body="<tptz:GetPresets>"+field+"</tptz:GetPresets>";
                else if(op==Operation.GOTO){
                    if(!token(preset))throw new IOException("Invalid preset");
                    body="<tptz:GotoPreset>"+field+"<tptz:PresetToken>"+esc(preset)+"</tptz:PresetToken></tptz:GotoPreset>";
                }else if(op==Operation.STOP)body="<tptz:Stop>"+field+"<tptz:PanTilt>true</tptz:PanTilt><tptz:Zoom>false</tptz:Zoom></tptz:Stop>";
                else{
                    if(direction==null||step==null||op.continuous()!=(step==Step.PULSE))throw new IOException("Invalid move");
                    double x=direction==Direction.LEFT?-step.value:direction==Direction.RIGHT?step.value:0;
                    double y=direction==Direction.DOWN?-step.value:direction==Direction.UP?step.value:0;
                    if(op.continuous()){
                        int seconds=op==Operation.HOLD?PtzPulse.HOLD_SECONDS:1;
                        body="<tptz:ContinuousMove>"+field+"<tptz:Velocity><tt:PanTilt x=\""+x+"\" y=\""+y+
                            "\" space=\""+VELOCITY+"\"/></tptz:Velocity><tptz:Timeout>PT"+seconds+"S</tptz:Timeout></tptz:ContinuousMove>";
                    }else body="<tptz:RelativeMove>"+field+"<tptz:Translation><tt:PanTilt x=\""+x+"\" y=\""+y+"\" space=\""+GENERIC+"\"/></tptz:Translation></tptz:RelativeMove>";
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
        if(xml.startsWith("\uFEFF"))xml=xml.substring(1);
        if(xml.endsWith("\u0000"))xml=xml.substring(0,xml.length()-1);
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
            boolean unsupported=false;
            Node code=fault.child(SOAP,"Code");
            for(int i=0;code!=null&&i<4;i++){
                String reason=value(code,SOAP,"Value");
                if(reason.matches("([A-Za-z0-9_.-]+:)?(NotAuthorized|FailedAuthentication|InvalidSecurity)"))
                    throw new CameraAccessDenied();
                if(reason.matches("([A-Za-z0-9_.-]+:)?(ActionNotSupported|OptionalActionNotImplemented|NoSuchService|NotImplemented)"))
                    unsupported=true;
                code=code.child(SOAP,"Subcode");
            }
            if(unsupported)throw new OnvifFailure.Unsupported();
            throw new IOException("SOAP fault");
        }
        Node result=body.child(ns,name);if(result==null)throw new IOException("SOAP fault or wrong response");return result;
    }
    static void checkAccessFault(byte[] bytes)throws CameraAccessDenied,OnvifFailure.Unsupported{
        try{response(bytes,SOAP,"Fault");}
        catch(CameraAccessDenied | OnvifFailure.Unsupported rejected){throw rejected;}
        catch(Exception ignored){/* All other HTTP 500 responses remain failures. */}
    }
    private static Node required(Node node,String ns,String name)throws IOException{
        Node found=node.child(ns,name);if(found==null)throw new IOException("Missing response element");return found;
    }
    private static String cameraUri(String value,String host) {
        // Some embedded servers publish the listening address. Substitute only literal
        // placeholders, without DNS, then run normal peer/port/path validation.
        if(ConnectLan.parsePrivateV4(host)==null)return value;
        return value.replaceFirst("^(https?://|rtsp://)(0\\.0\\.0\\.0|localhost)(?=[:/])","$1"+host);
    }
    private static String verified(String raw,String host)throws IOException{
        if(raw.isEmpty())throw new OnvifFailure.Unsupported();
        String endpoint=OnvifDiscoveryCodec.endpoint(cameraUri(raw,host),ConnectLan.parsePrivateV4(host));
        if(endpoint==null)throw new IOException("Service endpoint denied");
        return endpoint;
    }
    static String serviceEndpoint(byte[] bytes,String host,String service)throws Exception{
        if(!MEDIA.equals(service)&&!PTZ.equals(service))throw new IOException("Unexpected service");
        Node list=response(bytes,DEVICE,"GetServicesResponse");
        String found=null;
        for(Node entry:list.children){
            if(!DEVICE.equals(entry.ns)||!"Service".equals(entry.name)||!service.equals(value(entry,DEVICE,"Namespace")))continue;
            String candidate=verified(value(entry,DEVICE,"XAddr"),host);
            if(found!=null&&!found.equals(candidate))throw new IOException("Ambiguous service");
            found=candidate;
        }
        if(found==null)throw new OnvifFailure.Unsupported();
        return found;
    }
    private static String capability(byte[] bytes,String host,String key)throws Exception{
        Node body=response(bytes,DEVICE,"GetCapabilitiesResponse");
        Node caps=body.child(DEVICE,"Capabilities");
        Node service=caps==null?null:caps.child(TT,key);
        if(service==null)throw new OnvifFailure.Unsupported();
        return verified(value(service,TT,"XAddr"),host);
    }
    static String mediaEndpoint(byte[] bytes,String host)throws Exception{
        return capability(bytes,host,"Media");
    }
    static final class Profile {
        final String token,name,encoding,ptzConfig,sourceToken;final int width,height;
        final boolean defaultVelocity;
        Profile(String token,String name,String encoding,int width,int height,String ptzConfig){this(token,name,encoding,width,height,ptzConfig,"");}
        Profile(String token,String name,String encoding,int width,int height,String ptzConfig,String sourceToken){
            this(token,name,encoding,width,height,ptzConfig,sourceToken,false);
        }
        Profile(String token,String name,String encoding,int width,int height,String ptzConfig,String sourceToken,boolean velocity){
            defaultVelocity=velocity;this.token=token;this.name=name;this.encoding=encoding;this.width=width;this.height=height;this.ptzConfig=ptzConfig;this.sourceToken=sourceToken;}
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
                resolution==null?0:dimension(value(resolution,TT,"Height")),ptz!=null&&token(ptz.token)?ptz.token:"",token(source)?source:"",
                ptz!=null&&VELOCITY.equals(value(ptz,TT,"DefaultContinuousPanTiltVelocitySpace"))));
            if(result.size()>=16)break;
        }
        result.sort(Comparator.comparing((Profile p)->!"H264".equals(p.encoding)).thenComparingLong(Profile::pixels));
        return result;
    }
    // A substream can omit PTZ while its main stream has it. Do not select another lens.
    static Profile controlProfile(List<Profile> profiles,String token){
        Profile selected=null;
        for(Profile profile:profiles)if(profile.token.equals(token)){
            if(selected!=null)return null;
            selected=profile;
        }
        if(selected==null)return null;
        if(!selected.ptzConfig.isEmpty())return selected;
        if(selected.sourceToken.isEmpty())return null;
        Profile match=null;
        for(Profile profile:profiles){
            if(profile.ptzConfig.isEmpty()||!profile.sourceToken.equals(selected.sourceToken))continue;
            if(match!=null&&!match.ptzConfig.equals(profile.ptzConfig))return null;
            match=profile;
        }
        return match;
    }
    static String ptzEndpoint(byte[] bytes,String host)throws Exception{
        return capability(bytes,host,"PTZ");
    }
    /** Allow only the conventional PTZ sibling path on the same origin. */
    static String manualPtzEndpoint(String device,java.net.InetAddress peer){
        String checked=OnvifDiscoveryCodec.endpoint(device,peer);
        if(checked==null)return null;
        URI uri=URI.create(checked);
        String path=uri.getRawPath();
        if(!"/onvif/device_service".equals(path)&&!"/onvif/device_service/".equals(path))return null;
        return OnvifDiscoveryCodec.endpoint(uri.resolve("/onvif/ptz_service").toASCIIString(),peer);
    }
    private static boolean range(Node node,double value)throws IOException{
        try{
            double min=Double.parseDouble(required(node,TT,"Min").value()),max=Double.parseDouble(required(node,TT,"Max").value());
            return Double.isFinite(min)&&Double.isFinite(max)&&min<=value&&max>=value;
        }catch(NumberFormatException invalid){return false;}
    }
    static void validateOptions(byte[] bytes)throws Exception{
        required(response(bytes,PTZ,"GetConfigurationOptionsResponse"),PTZ,"PTZConfigurationOptions");
    }
    static boolean relativeSupported(byte[] bytes,Step step)throws Exception{
        if(step==Step.PULSE)return false;
        return spaceSupported(bytes,step,"RelativePanTiltTranslationSpace",GENERIC,0);
    }
    static boolean pulseSupported(byte[] bytes)throws Exception{
        return spaceSupported(bytes,Step.PULSE,"ContinuousPanTiltVelocitySpace",VELOCITY,1);
    }
    static boolean holdSupported(byte[] bytes)throws Exception{
        return spaceSupported(bytes,Step.PULSE,"ContinuousPanTiltVelocitySpace",VELOCITY,PtzPulse.HOLD_SECONDS);
    }
    // Published PTZ examples use SpaceURI / Xrange while the schema uses URI / XRange.
    private static Node spaceField(Node space,String primary,String alternate)throws IOException{
        Node first=space.child(TT,primary),second=space.child(TT,alternate);
        if(first!=null&&second!=null)throw new IOException("Ambiguous PTZ space");
        return first!=null?first:second;
    }
    private static boolean spaceSupported(byte[] bytes,Step step,String kind,String uri,int seconds)throws Exception{
        Node options=required(response(bytes,PTZ,"GetConfigurationOptionsResponse"),PTZ,"PTZConfigurationOptions");
        if(step==Step.PULSE){
            Node timeout=options.child(TT,"PTZTimeout");
            if(timeout!=null){
                java.time.Duration min=java.time.Duration.parse(required(timeout,TT,"Min").value());
                java.time.Duration max=java.time.Duration.parse(required(timeout,TT,"Max").value());
                java.time.Duration requested=java.time.Duration.ofSeconds(seconds);
                if(min.isNegative()||min.compareTo(requested)>0||max.compareTo(requested)<0)return false;
            }
        }
        Node spaces=required(options,TT,"Spaces");
        for(Node space:spaces.children){
            if(!TT.equals(space.ns)||!kind.equals(space.name))continue;
            Node address=spaceField(space,"URI","SpaceURI");
            if(address==null||!uri.equals(address.value()))continue;
            Node x=spaceField(space,"XRange","Xrange"),y=spaceField(space,"YRange","Yrange");
            if(x==null||y==null)continue;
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
        if(op!=Operation.RELATIVE&&!op.continuous()&&op!=Operation.GOTO&&op!=Operation.STOP)throw new IOException("Invalid response type");
        response(bytes,PTZ,op.continuous()?"ContinuousMoveResponse":op==Operation.RELATIVE?"RelativeMoveResponse":op==Operation.GOTO?"GotoPresetResponse":"StopResponse");
    }
    static String snapshot(byte[] bytes,String mediaEndpoint)throws Exception{
        Node media=required(response(bytes,MEDIA,"GetSnapshotUriResponse"),MEDIA,"MediaUri");
        String uri=myicsee.core.SnapshotPolicy.endpoint(required(media,TT,"Uri").value(),mediaEndpoint);
        if(uri==null)throw new IOException("Snapshot endpoint denied");
        return uri;
    }
    static String stream(byte[] bytes,String host)throws Exception{
        Node media=required(response(bytes,MEDIA,"GetStreamUriResponse"),MEDIA,"MediaUri");
        String uri=cameraUri(required(media,TT,"Uri").value(),host);
        if(uri.length()>512||!CameraProfile.validEndpoint(uri)||!host.equals(URI.create(uri).getHost()))throw new IOException("Stream endpoint denied");
        return uri;
    }
}
