package myicsee.app.camera;

import java.net.InetAddress;
import org.junit.Test;
import static org.junit.Assert.*;

public class WifiRouteTest {
    @Test public void onlyCorroboratedPhysicalWifiAndCorrectBroadcast() throws Exception {
        InetAddress local = InetAddress.getByName("192.168.8.12");
        assertTrue(WifiRoute.accepts("wlan0", local, 24, 0, true));
        assertTrue(WifiRoute.accepts("wlan1", local, 24, 0x0C08A8C0, false));
        assertFalse(WifiRoute.accepts("wlan0", local, 24, 0, false));
        assertFalse(WifiRoute.accepts("wlan0", local, 24, 0x1808A8C0, true));
        for (String name : new String[]{"tun0", "rmnet0", "eth0", "p2p0", "ap0", "wg0"})
            assertFalse(WifiRoute.accepts(name, local, 24, 0x0C08A8C0, true));
        assertEquals("192.168.8.255", WifiRoute.broadcast(local, 24).getHostAddress());
        assertEquals("192.168.9.255", WifiRoute.broadcast(local, 23).getHostAddress());
        assertEquals("192.168.8.15", WifiRoute.broadcast(local, 28).getHostAddress());
    }
}
