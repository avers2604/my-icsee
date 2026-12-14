package myicsee.app.camera;

import java.net.InetAddress;
import org.junit.Test;

/** Canonical numeric private IPv4 only; never resolve names. */
public class ConnectLanAddressTest {
    private static void verify(boolean condition) {
        if (!condition) throw new AssertionError("LAN address policy failed");
    }

    @Test public void acceptsOnlyCanonicalPrivateAddresses() {
        for (String value : new String[]{"10.0.0.1", "172.16.0.1", "172.31.255.254", "192.168.1.9"}) {
            InetAddress address = ConnectLan.parsePrivateV4(value);
            verify(address != null && value.equals(address.getHostAddress()));
        }
        for (String value : new String[]{null, "", "192.168.265", "192.168.001.9", "3232235785", "192.168.1.256", "localhost", "camera.local", "192.168.1.9 ", "192.168.1.+9", "192.168.1.9.", "::ffff:192.168.1.9", "127.0.0.1", "172.32.0.1", "169.254.1.1", "8.8.8.8"}) {
            verify(ConnectLan.parsePrivateV4(value) == null);
        }
    }

    public static void main(String[] args) {
        new ConnectLanAddressTest().acceptsOnlyCanonicalPrivateAddresses();
        System.out.println("Canonical private IPv4 tests passed");
    }
}
