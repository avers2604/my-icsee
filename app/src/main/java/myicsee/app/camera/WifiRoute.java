package myicsee.app.camera;

import android.content.Context;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import java.io.IOException;
import java.net.*;
import java.util.*;

/** A VPN may hide the separate Android Wi-Fi Network. Only accept one corroborated Wi-Fi interface. */
final class WifiRoute {
    final InetAddress ip;
    final int prefix, index;

    WifiRoute(InetAddress ip, int prefix, int index) {
        this.ip = ip;
        this.prefix = prefix;
        this.index = index;
    }

    @SuppressWarnings("deprecation")
    private static int reportedIp(Context context) {
        try {
            WifiManager manager = context.getApplicationContext().getSystemService(WifiManager.class);
            WifiInfo info = manager == null ? null : manager.getConnectionInfo();
            return info == null ? 0 : info.getIpAddress();
        } catch (RuntimeException unavailable) {
            return 0;
        }
    }

    static boolean accepts(String name, InetAddress ip, int prefix, int reported, boolean wifiTransport) {
        if (name == null || !name.matches("(wlan|swlan|wifi)[0-9]+") ||
                !ConnectLan.privateV4(ip) || prefix < 8 || prefix > 30) return false;
        if (reported == 0) return wifiTransport;
        byte[] raw = ip.getAddress();
        int address = 0;
        for (int i = 0; i < 4; i++) address |= (raw[i] & 255) << (8 * i);
        return reported == address;
    }

    static WifiRoute find(Context context, boolean wifiTransport) {
        try {
            int reported = reportedIp(context);
            WifiRoute found = null;
            Enumeration<NetworkInterface> all = NetworkInterface.getNetworkInterfaces();
            while (all != null && all.hasMoreElements()) {
                NetworkInterface wifi = all.nextElement();
                if (!wifi.getName().matches("(wlan|swlan|wifi)[0-9]+") || !wifi.isUp()
                        || wifi.isPointToPoint() || wifi.isLoopback()) continue;
                for (InterfaceAddress entry : wifi.getInterfaceAddresses()) {
                    InetAddress ip = entry.getAddress();
                    int prefix = entry.getNetworkPrefixLength();
                    if (!accepts(wifi.getName(), ip, prefix, reported, wifiTransport)) continue;
                    if (found != null) return null;
                    found = new WifiRoute(ip, prefix, wifi.getIndex());
                }
            }
            return found;
        } catch (IOException | RuntimeException unavailable) {
            return null;
        }
    }

    boolean present() {
        try {
            NetworkInterface nic = NetworkInterface.getByInetAddress(ip);
            if (nic == null || nic.getIndex() != index || !nic.isUp()) return false;
            for (InterfaceAddress entry : nic.getInterfaceAddresses()) {
                if (ip.equals(entry.getAddress()) && entry.getNetworkPrefixLength() == prefix) return true;
            }
        } catch (IOException | RuntimeException unavailable) { return false; }
        return false;
    }

    static InetAddress broadcast(InetAddress local, int prefix) throws UnknownHostException {
        byte[] raw = local.getAddress();
        if (raw.length != 4 || prefix < 8 || prefix > 30) throw new UnknownHostException();
        for (int bit = prefix; bit < 32; bit++) raw[bit / 8] |= (byte)(128 >> (bit % 8));
        return InetAddress.getByAddress(raw);
    }

    /** UDP connect only asks Android for its selected source. No payload or credentials are sent. */
    static boolean systemSelects(InetAddress local, InetAddress peer) {
        try (DatagramSocket probe = new DatagramSocket()) {
            probe.setBroadcast(true);
            probe.connect(new InetSocketAddress(peer, XmDiscovery.PORT));
            return local.equals(probe.getLocalAddress());
        } catch (IOException | RuntimeException blocked) {
            return false;
        }
    }
}
