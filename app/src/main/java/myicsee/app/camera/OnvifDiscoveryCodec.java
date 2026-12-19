package myicsee.app.camera;

import java.net.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;
import java.io.StringReader;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;

/** Bounded, untrusted WS-Discovery response codec. No network or XML external resource resolution. */
final class OnvifDiscoveryCodec {
    static final int MAX_PACKET=16384;
    static final String SOAP="http://www.w3.org/2003/05/soap-envelope";
    static final String ADDR="http://schemas.xmlsoap.org/ws/2004/08/addressing";
    static final String ADDR_2005="http://www.w3.org/2005/08/addressing";
    static final String DISC="http://schemas.xmlsoap.org/ws/2005/04/discovery";
    private OnvifDiscoveryCodec(){}
    static String messageId(){return "urn:uuid:"+UUID.randomUUID();}
    static byte[] probe(String id){
        return typedProbe(id, "dn", "network", "NetworkVideoTransmitter");
    }
    static byte[] deviceProbe(String id){
        return typedProbe(id, "tds", "device", "Device");
    }
    static byte[] generalProbe(String id){
        return typedProbe(id, "tds", "device", "");
    }
    private static byte[] typedProbe(String id, String prefix, String service, String type){
        if(id==null||!id.matches("urn:uuid:[0-9a-f-]{36}"))throw new IllegalArgumentException("Invalid message id");
        return ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"+
            "<s:Envelope xmlns:s=\""+SOAP+"\" xmlns:a=\""+ADDR+"\" xmlns:d=\""+DISC+
            "\" xmlns:"+prefix+"=\"http://www.onvif.org/ver10/"+service+"/wsdl\">"+
            "<s:Header><a:MessageID>"+id+"</a:MessageID>"+
            "<a:To>urn:schemas-xmlsoap-org:ws:2005:04:discovery</a:To>"+
            "<a:Action>"+DISC+"/Probe</a:Action></s:Header>"+
            "<s:Body><d:Probe>"+(type.isEmpty()?"":"<d:Types>"+prefix+":"+type+"</d:Types>")+
            "</d:Probe></s:Body></s:Envelope>")
            .getBytes(StandardCharsets.UTF_8);
    }
    static String endpoint(String value,InetAddress sender){
        if(value==null||value.length()>512||!ConnectLan.privateV4(sender))return null;
        try{
            URI uri=new URI(value);
            String scheme=uri.getScheme(),host=uri.getHost();
            if(!("http".equals(scheme)||"https".equals(scheme))||!sender.getHostAddress().equals(host)
                ||uri.getRawUserInfo()!=null||uri.getRawFragment()!=null||uri.getRawQuery()!=null)return null;
            int port=uri.getPort();
            if(port!=-1&&(port<1||port>65535))return null;
            if(!uri.getRawAuthority().equals(host+(port==-1?"":":"+port)))return null;
            String path=uri.getRawPath();
            if(path==null||path.length()<2||!path.startsWith("/")||path.contains("//")||path.indexOf('%')>=0||
                !uri.normalize().getRawPath().equals(path)||path.chars().anyMatch(c->c<33||c>126)||
                Arrays.stream(path.split("/",-1)).anyMatch(p->p.equals(".")||p.equals("..")))return null;
            return uri.toASCIIString();
        }catch(Exception invalid){return null;}
    }
    static List<String> parse(byte[] packet,int length,String expectedId,InetAddress sender){
        if(expectedId==null)return Collections.emptyList();
        return parseReplies(packet,length,Collections.singleton(expectedId),sender);
    }
    static List<String> parseReplies(byte[] packet,int length,Set<String> issued,InetAddress sender){
        return parseReplies(packet,length,issued,sender,null);
    }
    static List<String> parseReplies(byte[] packet,int length,Set<String> issued,InetAddress sender,String generalId){
        return parseReplies(packet,length,issued,sender,generalId,null);
    }
    static List<String> parseReplies(byte[] packet,int length,Set<String> issued,InetAddress sender,String generalId,Set<String> hints){
        if(packet==null||length<1||length>MAX_PACKET||length>packet.length||issued==null||issued.isEmpty()||!ConnectLan.privateV4(sender))
            return Collections.emptyList();
        try{
            // Some cameras include a C string terminator in the UDP payload.
            if(packet[length-1]==0)length--;
            String xml=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(packet,0,length)).toString();
            if(xml.startsWith("\uFEFF"))xml=xml.substring(1);
            // Strict UTF-8 input plus no declarations/comments/CDATA other than the XML prolog:
            // blocks DTD, external entities and entity expansion even on differing Android SAX providers.
            if(xml.indexOf("<!")>=0||xml.indexOf('\u0000')>=0)return Collections.emptyList();
            SAXParserFactory factory=SAXParserFactory.newInstance();factory.setNamespaceAware(true);
            XMLReader reader=factory.newSAXParser().getXMLReader();
            Handler handler=new Handler(issued,sender);
            reader.setContentHandler(handler);reader.setErrorHandler(handler);
            reader.setEntityResolver((publicId,systemId)->{throw new SAXException("External entity denied");});
            reader.parse(new InputSource(new StringReader(xml)));
            if(!handler.valid())return Collections.emptyList();
            // The untyped request can also reach printers. Require an ONVIF service path.
            if(generalId!=null&&generalId.equals(handler.relationId))
                handler.endpoints.removeIf(endpoint -> !URI.create(endpoint).getRawPath()
                    .toLowerCase(Locale.ROOT).matches("/onvif([/_].*)?"));
            // Some devices return a hostname, stale IP or no XAddr. Only expose the actual
            // source as an unverified hint, never a service URL or an automatic login target.
            if(hints!=null&&handler.endpoints.isEmpty()&&handler.cameraHint)hints.add(sender.getHostAddress());
            return new ArrayList<>(handler.endpoints);
        }catch(Exception invalid){return Collections.emptyList();}
    }
    private static final class Handler extends DefaultHandler {
        final Set<String> expected;final InetAddress sender;
        final Set<String> endpoints=new LinkedHashSet<>();
        final List<String> path=new ArrayList<>();
        StringBuilder text;String capture,addressing,relationId;int elements,relations,actions;boolean related,action,cameraHint;
        Handler(Set<String> expected,InetAddress sender){this.expected=expected;this.sender=sender;}
        String node(String ns,String name){return ns+"#"+name;}
        boolean is(String... nodes){return path.equals(Arrays.asList(nodes));}
        @Override public void startElement(String ns,String name,String q,Attributes attrs)throws SAXException{
            if(++elements>256||path.size()>=16||attrs.getLength()>32||capture!=null)throw new SAXException("XML bounds");
            path.add(node(ns,name));
            if(path.size()==1&&!is(node(SOAP,"Envelope")))throw new SAXException("Not SOAP");
            if((ADDR.equals(ns)||ADDR_2005.equals(ns))&&is(node(SOAP,"Envelope"),node(SOAP,"Header"),node(ns,name))){
                if(addressing!=null&&!addressing.equals(ns))throw new SAXException("Mixed addressing");
                addressing=ns;
                if(name.equals("RelatesTo"))capture="relation";
                else if(name.equals("Action"))capture="action";
            }
            else if(is(node(SOAP,"Envelope"),node(SOAP,"Body"),node(DISC,"ProbeMatches"),node(DISC,"ProbeMatch"),node(DISC,"XAddrs")))capture="addresses";
            else if(is(node(SOAP,"Envelope"),node(SOAP,"Body"),node(DISC,"ProbeMatches"),node(DISC,"ProbeMatch"),node(DISC,"Scopes")))capture="scopes";
            if(capture!=null)text=new StringBuilder();
        }
        @Override public void characters(char[] ch,int start,int length)throws SAXException{
            if(capture==null)return;
            if(text.length()+length>2048)throw new SAXException("Text bounds");
            text.append(ch,start,length);
        }
        @Override public void endElement(String ns,String name,String q)throws SAXException{
            if(capture!=null){
                String value=text.toString().trim();
                if("relation".equals(capture)){relations++;relationId=value;related=expected.contains(value);}
                else if("action".equals(capture)){actions++;action=(DISC+"/ProbeMatches").equals(value);}
                else for(String part:value.split("\\s+")){
                    if("scopes".equals(capture)){
                        if(part.startsWith("onvif://www.onvif.org/type/video_encoder")||
                            part.startsWith("onvif://www.onvif.org/type/NetworkVideoTransmitter"))cameraHint=true;
                        continue;
                    }
                    if(part.length()<=512&&part.matches("(?i)https?://[a-z0-9._:-]+/onvif(/device_service)?/?"))cameraHint=true;
                    String valid=endpoint(part,sender);
                    if(valid!=null&&endpoints.size()<8)endpoints.add(valid);
                }
                capture=null;text=null;
            }
            if(path.isEmpty())throw new SAXException("Invalid path");
            path.remove(path.size()-1);
        }
        @Override public void error(SAXParseException e)throws SAXException{throw e;}
        @Override public void fatalError(SAXParseException e)throws SAXException{throw e;}
        boolean valid(){return relations==1&&related&&actions==1&&action&&path.isEmpty();}
    }
}
