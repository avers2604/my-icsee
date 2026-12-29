package myicsee.app.camera

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class HomeVpnTest {
    private fun allowed(
        host: String,
        subnet: String,
        prefix: Int,
    ) = HomeVpn.privateRoute(InetAddress.getByName(host), InetAddress.getByName(subnet), prefix)

    @Test
    fun onlySpecificPrivateRoutesForThisPeer() {
        assertTrue(allowed("192.168.9.9", "192.168.9.0", 24))
        assertTrue(allowed("10.0.5.2", "10.0.5.2", 32))
        assertTrue(allowed("172.31.9.20", "172.16.0.0", 12))
        assertFalse(allowed("192.168.9.9", "192.168.9.8", 32))
        assertFalse(allowed("192.168.9.9", "192.168.2.0", 24))
        assertFalse(allowed("192.168.9.255", "192.168.9.0", 24))
        assertFalse(allowed("192.168.9.9", "0.0.0.0", 0))
        assertFalse(allowed("10.1.1.1", "10.0.0.0", 7))
        assertFalse(allowed("203.0.113.8", "203.0.113.8", 32))
        assertFalse(allowed("127.0.0.1", "127.0.0.1", 32))
    }
}
