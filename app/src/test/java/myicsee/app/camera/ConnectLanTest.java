package myicsee.app.camera;
import java.net.InetAddress;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
public class ConnectLanTest {
    private static void expect(boolean expected,String local,String peer,int prefix)throws Exception{
        assertEquals(local+" / "+peer+" / "+prefix,expected,
            ConnectLan.sameSubnet(InetAddress.getByName(local),InetAddress.getByName(peer),prefix));
    }
    @Test public void onlyUsablePrivateUnicastHosts()throws Exception{
        expect(true,"192.168.10.2","192.168.10.3",24);
        expect(false,"192.168.10.2","192.168.10.0",24);
        expect(false,"192.168.10.2","192.168.10.255",24);
        expect(false,"192.168.10.0","192.168.10.2",24);
        expect(false,"192.168.10.255","192.168.10.2",24);
        expect(false,"192.168.10.2","192.168.11.3",24);
        expect(false,"192.168.10.2","192.168.10.2",24);
        expect(true,"10.2.1.1","10.2.1.2",30);
        expect(false,"10.2.1.1","10.2.1.3",30);
        expect(false,"10.2.1.1","10.2.1.0",30);
        expect(true,"172.20.10.1","172.20.10.255",23);
        expect(false,"172.20.10.1","172.20.11.255",23);
        expect(false,"10.2.1.1","10.2.1.2",31);
        expect(false,"10.2.1.1","8.8.8.8",8);
        expect(false,"192.168.10.2","::1",24);
        expect(false,"10.2.1.1","10.2.1.2",0);
    }
}
