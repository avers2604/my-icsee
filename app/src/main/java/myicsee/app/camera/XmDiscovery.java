package myicsee.app.camera;

import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Set;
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
        return query(false);
    }

    // OpenIPC/dms uses 0. alexshpilkin/dvrip uses the same IPSEARCH request with version 1.
    static byte[] query(boolean versionOne) {
        return ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
                .put(0, (byte)0xff).put(1, (byte)(versionOne ? 1 : 0))
                .putShort(14, (short)SEARCH).array();
    }

    static boolean matches(byte[] data, int length, InetAddress sender) {
        return matches(data, length, sender, null);
    }

    static boolean matches(byte[] data, int length, InetAddress sender, Set<String> hints) {
        if (data == null || length <= HEADER || length > LIMIT || length > data.length
                || !ConnectLan.privateV4(sender)) return false;
        ByteBuffer frame = ByteBuffer.wrap(data, 0, length).order(ByteOrder.LITTLE_ENDIAN);
        int size = frame.getInt(16);
        if (frame.get(0) != (byte)0xff || (frame.get(1) & 255) > 1 || frame.getShort(14) != RESPONSE
                || size <= 0 || size > length - HEADER || length - HEADER - size > 16) return false;
        // A few peers pad to a frame boundary. Only accept trailing NUL padding.
        for(int i=HEADER+size;i<length;i++)if(data[i]!=0)return false;
        while (size > 0 && data[HEADER + size - 1] == 0) size--;
        try {
            String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data, HEADER, size)).toString();
            if (!DvripJsonGuard.valid(json)) return false;
            JSONObject reply = new JSONObject(json);
            if (reply.has("Ret") && !Integer.valueOf(100).equals(reply.opt("Ret"))) return false;
            JSONObject net = reply.optJSONObject("NetWork.NetCommon");
            if (net == null) net = reply.optJSONObject("NetCommon");
            if (net == null || !(net.opt("HostIP") instanceof String ip)) return false;
            if (ip.equals(sender.getHostAddress())) return true;
            if (ip.matches("(0[xX])?[a-fA-F0-9]{8}")) {
                int encoded = ByteBuffer.wrap(sender.getAddress()).order(ByteOrder.LITTLE_ENDIAN).getInt();
                long value = Long.parseLong(ip.substring(ip.length() - 8), 16);
                if (Integer.toUnsignedLong(encoded) == value) return true;
                byte[] raw = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt((int)value).array();
                ip = InetAddress.getByAddress(raw).getHostAddress();
            }
            // A dual-interface unit can report a stale wired address via Wi-Fi. Only offer
            // the packet source for manual confirmation, never the address in the payload.
            if (hints != null && ("0.0.0.0".equals(ip) || ConnectLan.parsePrivateV4(ip) != null)
                    && (Integer.valueOf(34567).equals(net.opt("TCPPort")) ||
                    (net.opt("ChannelNum") instanceof Integer count && count > 0 && count <= 64
                            && "TCP".equals(net.opt("MonMode")))))
                hints.add(sender.getHostAddress());
            return false;
        } catch (Exception malformed) {
            return false;
        }
    }
}
