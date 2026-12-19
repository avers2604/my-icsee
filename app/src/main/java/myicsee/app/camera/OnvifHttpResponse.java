package myicsee.app.camera;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Minimal bounded HTTP/1.x response reader. No redirects, compression, cookies or HTTP authentication. */
final class OnvifHttpResponse {
    private static String line(InputStream in,int max)throws IOException{
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        while(data.size()<=max){
            int b=in.read();if(b==-1)throw new EOFException();
            if(b==13){if(in.read()!=10)throw new IOException("HTTP line");return data.toString("US-ASCII");}
            if(b<32||b>126)throw new IOException("HTTP header");data.write(b);
        }
        throw new IOException("HTTP bounds");
    }
    private static void copy(InputStream in,ByteArrayOutputStream out,int n,int maximum)throws IOException{
        if(n<0||n>maximum-out.size())throw new IOException("HTTP body bounds");
        byte[] buffer=new byte[4096];while(n>0){int read=in.read(buffer,0,Math.min(n,buffer.length));if(read<0)throw new EOFException();out.write(buffer,0,read);n-=read;}
    }
    static byte[] read(InputStream raw)throws IOException{return read(raw,OnvifMediaCodec.MAX_XML,false);}
    static byte[] jpeg(InputStream raw)throws IOException{return read(raw,myicsee.core.SnapshotPolicy.MAX_BYTES,true);}
    private static byte[] read(InputStream raw,int maximum,boolean jpeg)throws IOException{
        BufferedInputStream in=new BufferedInputStream(raw);
        String status=line(in,512);
        if(status.matches("HTTP/1\\.[01] (401|403)( .*)?"))throw new CameraAccessDenied();
        if(!jpeg&&status.matches("HTTP/1\\.[01] (404|405|501)( .*)?"))throw new OnvifFailure.Unsupported();
        boolean fault=!jpeg&&status.matches("HTTP/1\\.[01] 500( .*)?");
        if(!fault&&!status.matches("HTTP/1\\.[01] 200( .*)?"))throw new IOException("SOAP HTTP status");
        byte[] response=body(in,maximum,jpeg);
        if(fault){
            OnvifMediaCodec.checkAccessFault(response);
            throw new IOException("SOAP HTTP status");
        }
        return response;
    }
    private static byte[] body(BufferedInputStream in,int maximum,boolean jpeg)throws IOException{
        Map<String,String> headers=new HashMap<>();int total=0;
        for(int i=0;;i++){
            String line=line(in,2048);total+=line.length();if(i>48||total>8192)throw new IOException("HTTP header bounds");
            if(line.isEmpty())break;
            int colon=line.indexOf(':');if(colon<1)throw new IOException("HTTP header");
            String key=line.substring(0,colon).toLowerCase(Locale.ROOT);
            if(!key.matches("[a-z0-9-]+"))throw new IOException("HTTP header");
            if(headers.put(key,line.substring(colon+1).trim())!=null)throw new IOException("Duplicate HTTP header");
        }
        if(headers.containsKey("content-encoding")&&!"identity".equalsIgnoreCase(headers.get("content-encoding")))throw new IOException("Encoding denied");
        if(jpeg&&!"image/jpeg".equalsIgnoreCase(headers.get("content-type")))throw new IOException("JPEG content type required");
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        String transfer=headers.get("transfer-encoding"),length=headers.get("content-length");
        if(transfer!=null){
            if(length!=null||!"chunked".equalsIgnoreCase(transfer))throw new IOException("Transfer denied");
            for(int chunks=0;chunks<256;chunks++){
                String n=line(in,32);
                if(!n.matches("0{0,8}[0-9a-fA-F]{1,5}"))throw new IOException("Chunk length");
                int size=Integer.parseInt(n,16);
                if(size==0){if(!line(in,2048).isEmpty())throw new IOException("Trailers denied");return out.toByteArray();}
                copy(in,out,size,maximum);if(!line(in,0).isEmpty())throw new IOException("Chunk separator");
            }
            throw new IOException("Chunk limit");
        }else if(length!=null){
            if(!length.matches("0{0,16}[0-9]{1,7}"))throw new IOException("Length");
            copy(in,out,Integer.parseInt(length),maximum);return out.toByteArray();
        }else{
            byte[] buffer=new byte[4096];for(int n;(n=in.read(buffer))!=-1;){if(n>maximum-out.size())throw new IOException("Body limit");out.write(buffer,0,n);}
            return out.toByteArray();
        }
    }
}
