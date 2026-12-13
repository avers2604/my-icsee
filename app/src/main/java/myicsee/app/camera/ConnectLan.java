package myicsee.app.camera;
import java.net.InetAddress;

final class ConnectLan {
    private ConnectLan(){}
    static boolean privateV4(InetAddress address) {
        if(address==null)return false;
        byte[] b=address.getAddress();
        if(b.length!=4)return false;
        int x=b[0]&255,y=b[1]&255;
        return x==10||(x==172&&y>=16&&y<=31)||(x==192&&y==168);
    }
    static boolean sameSubnet(InetAddress local,InetAddress peer,int prefix) {
        if(!privateV4(local)||!privateV4(peer)||prefix<8||prefix>30||local.equals(peer))return false;
        byte[] a=local.getAddress(),b=peer.getAddress();
        for(int i=0;i<4;i++){
            int bits=Math.max(0,Math.min(8,prefix-i*8));
            int mask=(0xff<<(8-bits))&0xff;
            if(((a[i]^b[i])&mask)!=0)return false;
        }
        // Both endpoints must be usable unicast hosts, not subnet or broadcast addresses.
        return usableHost(a,prefix)&&usableHost(b,prefix);
    }
    private static boolean usableHost(byte[] address,int prefix){
        long value=0;
        for(byte octet:address)value=(value<<8)|(octet&255);
        long hostMask=(1L<<(32-prefix))-1;
        long host=value&hostMask;
        return host!=0&&host!=hostMask;
    }
}
