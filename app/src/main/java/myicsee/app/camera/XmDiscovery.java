package myicsee.app.camera;

import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import myicsee.core.DvripJsonGuard;
import org.json.JSONObject;

/** LAN-only XM IPSEARCH. This protocol reports a host, not a verified ONVIF service. */
final class XmDiscovery {
    static final int PORT = 34569;
    static final int LIMIT = 8192;
    private static final int HEADER = 20;
    private static final int SEARCH = 1530;
    private static final int RESPONSE = 1531;

    private XmDiscovery() {}

    static byte[] query() {
        return ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
                .put(0, (byte)0xff).putShort(14, (short)SEARCH).array();
    }

    static boolean matches(byte[] data, int length, InetAddress sender) {
        if (data == null || length <= HEADER || length > LIMIT || length > data.length
                || !ConnectLan.privateV4(sender)) return false;
        ByteBuffer frame = ByteBuffer.wrap(data, 0, length).order(ByteOrder.LITTLE_ENDIAN);
        int size = frame.getInt(16);
        if (frame.get(0) != (byte)0xff || (frame.get(1) & 255) > 1 || frame.getShort(14) != RESPONSE
                || size <= 0 || size > length - HEADER || length - HEADER - size > 16) return false;
        // A few peers pad to a frame boundary. Only accept trailing NUL padding.
        for(int i=HEADER+size;i<length;i++)if(data[i]!=0)return false;
        if (data[HEADER + size - 1] == 0) size--;
        try {
            String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data, HEADER, size)).toString().trim();
            if (!DvripJsonGuard.valid(json)) return false;
            JSONObject reply = new JSONObject(json);
            if (reply.has("Ret") && !Integer.valueOf(100).equals(reply.opt("Ret"))) return false;
            JSONObject net = reply.optJSONObject("NetWork.NetCommon");
            if (net == null) net = reply.optJSONObject("NetCommon");
            if (net == null || !(net.opt("HostIP") instanceof String ip)) return false;
            if (ip.equals(sender.getHostAddress())) return true;
            if (!ip.matches("(0[xX])?[a-fA-F0-9]{8}")) return false;
            int encoded = ByteBuffer.wrap(sender.getAddress()).order(ByteOrder.LITTLE_ENDIAN).getInt();
            return Integer.toUnsignedLong(encoded) == Long.parseLong(ip.substring(ip.length() - 8), 16);
        } catch (Exception malformed) {
            return false;
        }
    }
}
