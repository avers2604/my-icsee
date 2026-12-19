package myicsee.app.camera;

import java.io.*;
import java.net.InetAddress;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class LocalCameraSetupTest {
    private static byte[] xm(String json) {
        byte[] content = (json + "\n\0").getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(20 + content.length).order(ByteOrder.LITTLE_ENDIAN)
                .put((byte)255).put((byte)1).putShort((short)0).putLong(0)
                .putShort((short)0).putShort((short)1531).putInt(content.length).put(content).array();
    }

    @Test public void xmSearchIsReadOnlyAndBindsHostToSource() throws Exception {
        byte[] query = XmDiscovery.query();
        assertEquals(20, query.length);
        ByteBuffer fields = ByteBuffer.wrap(query).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(1530, fields.getShort(14));
        assertEquals(0, fields.getInt(16));
        InetAddress sender = InetAddress.getByName("192.168.8.23");
        byte[] data = xm("{\"Ret\":100,\"NetWork.NetCommon\":{\"HostIP\":\"0x1708A8C0\"}}");
        assertTrue(XmDiscovery.matches(data, data.length, sender));
        assertFalse(XmDiscovery.matches(data, data.length, InetAddress.getByName("192.168.8.24")));
        assertFalse(XmDiscovery.matches(data, data.length - 1, sender));
        assertFalse(XmDiscovery.matches(data, data.length + 1, sender));
        data[14] = 0;
        assertFalse(XmDiscovery.matches(data, data.length, sender));
        for (String invalid : List.of("{}", "{\"NetCommon\":{\"HostIP\":\"192.168.8.23\",\"HostIP\":\"192.168.8.23\"}}",
                "{\"Ret\":105,\"NetCommon\":{\"HostIP\":\"192.168.8.23\"}}")) {
            byte[] raw = xm(invalid);
            assertFalse(XmDiscovery.matches(raw, raw.length, sender));
        }
    }

    @Test public void generalDiscoveryExcludesUnrelatedServices() throws Exception {
        String id = OnvifDiscoveryCodec.messageId();
        String query = new String(OnvifDiscoveryCodec.generalProbe(id), StandardCharsets.UTF_8);
        assertFalse(query.contains("d:Types"));
        assertTrue(query.contains(id));
        String target = "http://192.168.8.23/onvif/device_service";
        String xml = "<s:Envelope xmlns:s=\"" + OnvifDiscoveryCodec.SOAP + "\" xmlns:a=\"" +
                OnvifDiscoveryCodec.ADDR + "\" xmlns:d=\"" + OnvifDiscoveryCodec.DISC + "\">" +
                "<s:Header><a:RelatesTo>" + id + "</a:RelatesTo><a:Action>" + OnvifDiscoveryCodec.DISC +
                "/ProbeMatches</a:Action></s:Header><s:Body><d:ProbeMatches><d:ProbeMatch>" +
                "<d:XAddrs>http://192.168.8.23/printer " + target + " http://192.168.8.25/onvif</d:XAddrs>" +
                "</d:ProbeMatch></d:ProbeMatches></s:Body></s:Envelope>";
        byte[] reply = xml.getBytes(StandardCharsets.UTF_8);
        InetAddress host = InetAddress.getByName("192.168.8.23");
        assertEquals(List.of(target), OnvifDiscoveryCodec.parseReplies(reply, reply.length, Set.of(id), host, id));
        assertTrue(OnvifDiscoveryCodec.parseReplies(reply, reply.length, Set.of("other"), host, id).isEmpty());
        Set<String> hints = new HashSet<>();
        byte[] stale = xml.replace(target, "http://camera.local/onvif/device_service").getBytes(StandardCharsets.UTF_8);
        assertTrue(OnvifDiscoveryCodec.parseReplies(stale, stale.length, Set.of("other"), host, id, hints).isEmpty());
        assertTrue(hints.isEmpty());
        assertTrue(OnvifDiscoveryCodec.parseReplies(stale, stale.length, Set.of(id), host, id, hints).isEmpty());
        assertEquals(Set.of("192.168.8.23"), hints);
    }

    @Test public void allowExplicitGuestControlAndNeverAcceptOrphanPasswords() {
        assertTrue(ControlFields.valid("", ""));
        assertTrue(ControlFields.valid("viewer", ""));
        assertTrue(ControlFields.valid("viewer", "example"));
        assertFalse(ControlFields.valid("", "example"));
        assertFalse(ControlFields.valid("  ", ""));
        assertFalse(ControlFields.valid("viewer", "x\ny"));
    }

    @Test public void anonymousOnvifOmitsUsernameToken() throws Exception {
        for (OnvifMediaCodec.Operation op : List.of(OnvifMediaCodec.Operation.CAPABILITIES,
                OnvifMediaCodec.Operation.PROFILES, OnvifMediaCodec.Operation.STREAM)) {
            String xml = new String(OnvifMediaCodec.request(op, "main", "", ""), StandardCharsets.UTF_8);
            assertFalse(xml.contains("<wsse:Security"));
            assertFalse(xml.contains("<wsse:UsernameToken"));
            assertFalse(xml.contains("PasswordDigest"));
        }
        assertThrows(IOException.class, () -> OnvifMediaCodec.request(
                OnvifMediaCodec.Operation.PROFILES, null, "", "private"));
    }

    @Test public void specificFeedbackOnlyForAccessFailures() throws Exception {
        String fault = "<s:Envelope xmlns:s=\"" + OnvifMediaCodec.SOAP + "\"><s:Body><s:Fault><s:Code>" +
                "<s:Value>s:Sender</s:Value><s:Subcode><s:Value>ter:NotAuthorized</s:Value>" +
                "</s:Subcode></s:Code></s:Fault></s:Body></s:Envelope>";
        assertThrows(CameraAccessDenied.class, () -> OnvifMediaCodec.profiles(fault.getBytes(StandardCharsets.UTF_8)));
        for (String status : List.of("401 Unauthorized", "403 Forbidden", "500 Server Error")) {
            byte[] data = ("HTTP/1.1 " + status + "\r\n\r\n" + fault).getBytes(StandardCharsets.UTF_8);
            assertThrows(CameraAccessDenied.class, () -> OnvifHttpResponse.read(new ByteArrayInputStream(data)));
        }
        byte[] other = ("HTTP/1.1 500 Error\r\n\r\n" + fault.replace("NotAuthorized", "Unsupported")).getBytes(StandardCharsets.UTF_8);
        IOException error = assertThrows(IOException.class, () -> OnvifHttpResponse.read(new ByteArrayInputStream(other)));
        assertFalse(error instanceof CameraAccessDenied);
    }
}
