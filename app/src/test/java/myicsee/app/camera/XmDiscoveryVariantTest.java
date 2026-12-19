package myicsee.app.camera;

import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class XmDiscoveryVariantTest {
    private static final InetAddress SENDER = ConnectLan.parsePrivateV4("192.168.8.23");

    private static byte[] reply(String fields) {
        byte[] body = ("{\"Ret\":100,\"NetWork.NetCommon\":{" + fields + "}}\n\0\0")
                .getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(20 + body.length).order(ByteOrder.LITTLE_ENDIAN)
                .put((byte)255).put((byte)1).putShort((short)0).putLong(0)
                .putShort((short)0).putShort((short)1531).putInt(body.length).put(body).array();
    }

    @Test public void onlyTheVersionByteChangesBetweenReadOnlyRequests() {
        byte[] v0 = XmDiscovery.query();
        byte[] v1 = XmDiscovery.query(true);
        assertEquals(20, v1.length);
        assertEquals(1, v1[1]);
        assertEquals(0, v0[1]);
        v0[1] = 1;
        assertArrayEquals(v0, v1);
        ByteBuffer frame = ByteBuffer.wrap(v1).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(1530, frame.getShort(14));
        assertEquals(0, frame.getInt(16));
    }

    @Test public void acceptsNulPaddingWithinDeclaredSize() {
        Set<String> hints = new HashSet<>();
        byte[] data = reply("\"HostIP\":\"0x1708A8C0\"");
        assertTrue(XmDiscovery.matches(data, data.length, SENDER, hints));
        data[data.length - 1] = 1;
        assertFalse(XmDiscovery.matches(data, data.length, SENDER, hints));
        data[data.length - 1] = 0;
        data[26] = 0;
        assertFalse(XmDiscovery.matches(data, data.length, SENDER, hints));
        assertTrue(hints.isEmpty());
    }

    @Test public void stalePrivateHostIsOnlyAHintAndOnlyForActualSender() {
        for (String fields : new String[] {
                "\"HostIP\":\"192.168.9.48\",\"TCPPort\":34567",
                "\"HostIP\":\"0x3009A8C0\",\"ChannelNum\":2,\"MonMode\":\"TCP\"",
                "\"HostIP\":\"0.0.0.0\",\"TCPPort\":34567"}) {
            Set<String> hints = new HashSet<>();
            byte[] data = reply(fields);
            assertFalse(XmDiscovery.matches(data, data.length, SENDER, hints));
            assertEquals(Set.of("192.168.8.23"), hints);
        }
    }

    @Test public void badOrAmbiguousDataDoesNotCreateHints() {
        for (String fields : new String[] {
                "\"HostIP\":\"192.168.9.48\"",
                "\"HostIP\":\"192.168.9.48\",\"TCPPort\":12345",
                "\"HostIP\":\"127.0.0.1\",\"TCPPort\":34567",
                "\"HostIP\":\"camera.local\",\"TCPPort\":34567",
                "\"HostIP\":\"192.168.9.48\",\"HostIP\":\"192.168.8.23\",\"TCPPort\":34567"}) {
            Set<String> hints = new HashSet<>();
            byte[] data = reply(fields);
            assertFalse(XmDiscovery.matches(data, data.length, SENDER, hints));
            assertTrue(hints.isEmpty());
        }
    }
}
