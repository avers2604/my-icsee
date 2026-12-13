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
        return true;
    }
}
