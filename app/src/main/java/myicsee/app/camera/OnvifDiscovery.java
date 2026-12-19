package myicsee.app.camera;

import android.content.Context;
import android.net.ConnectivityManager;
import android.os.SystemClock;
import java.io.IOException;
import java.net.*;
import java.util.*;
import myicsee.app.R;

/** One foreground, user-started, bounded multicast discovery. No scanning or credentials. */
final class OnvifDiscovery implements AutoCloseable {
    static final int MAX_RESULTS = 16;
    private static final int MAX_PACKETS = 64;
    private static final int DURATION_MS = 6000;
    private static final int[] SEND_AT_MS = {0, 350, 1050, 1750};

    static final class Result {
        final String host, deviceService;

        Result(String host, String deviceService) {
            this.host = host;
            this.deviceService = deviceService;
        }
    }

    interface SocketProvider {
        MulticastSocket open() throws IOException;
    }

    private final SocketProvider sockets;

    OnvifDiscovery() {
        this(() -> new MulticastSocket(null));
    }

    OnvifDiscovery(SocketProvider sockets) {
        this.sockets = sockets;
    }

    private volatile boolean closed;
    private DatagramSocket socket;

    private synchronized boolean own(DatagramSocket next) {
        if (closed) return false;
        socket = next;
        return true;
    }

    List<Result> search(Context context) throws DiscoveryFailure {
        if (closed) return Collections.emptyList();
        ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        CameraLan lan = null;
        try {
            lan = CameraLan.select(cm, null);
            try (MulticastSocket udp = sockets.open()) {
                if (!own(udp)) return Collections.emptyList();
                InetAddress local = lan.local.getAddress();
                // Bind an unconnected socket only. Replies arrive by unicast on its ephemeral port.
                udp.bind(new InetSocketAddress(local, 0));
                lan.network.bindSocket(udp);
                NetworkInterface nic = NetworkInterface.getByInetAddress(local);
                if (nic != null) udp.setNetworkInterface(nic);
                udp.setTimeToLive(1);
                return exchange(cm, lan, udp);
            }
        } catch (DiscoveryFailure cause) {
            throw cause;
        } catch (IOException | SecurityException cause) {
            if (closed) return Collections.emptyList();
            if (lan != null) {
                try {
                    lan.check(cm);
                } catch (SecurityException denied) {
                    throw new DiscoveryFailure(R.string.discovery_denied);
                }
                if (lan.vpnActive) throw new DiscoveryFailure(R.string.discovery_vpn_socket);
            }
            throw new DiscoveryFailure(cause instanceof SecurityException
                    ? R.string.discovery_denied : R.string.discovery_socket);
        } finally {
            synchronized (this) { socket = null; }
        }
    }

    private List<Result> exchange(ConnectivityManager cm, CameraLan lan, DatagramSocket udp) throws IOException {
        Map<String, Result> results = new LinkedHashMap<>();
        String[] ids = {OnvifDiscoveryCodec.messageId(), OnvifDiscoveryCodec.messageId()};
        byte[][] probes = {OnvifDiscoveryCodec.probe(ids[0]), OnvifDiscoveryCodec.deviceProbe(ids[1])};
        Set<String> issued = new HashSet<>();
        InetAddress multicast = InetAddress.getByAddress(new byte[]{(byte)239, (byte)255, (byte)255, (byte)250});
        byte[] buffer = new byte[OnvifDiscoveryCodec.MAX_PACKET + 1];
        long start = SystemClock.elapsedRealtime();
        int sent = 0, packets = 0;
        boolean localReply = false;
        while (!closed && packets < MAX_PACKETS && results.size() < MAX_RESULTS) {
            lan.check(cm);
            long elapsed = SystemClock.elapsedRealtime() - start;
            if (elapsed >= DURATION_MS) break;
            if (sent < SEND_AT_MS.length && elapsed >= SEND_AT_MS[sent]) {
                int index = sent++ % probes.length;
                byte[] request = probes[index];
                udp.send(new DatagramPacket(request, request.length, multicast, 3702));
                issued.add(ids[index]);
            }
            udp.setSoTimeout((int)Math.min(350, DURATION_MS - elapsed));
            DatagramPacket response = new DatagramPacket(buffer, buffer.length);
            try {
                udp.receive(response);
            } catch (SocketTimeoutException wait) {
                continue;
            }
            packets++;
            InetAddress sender = response.getAddress();
            if (!ConnectLan.sameSubnet(lan.local.getAddress(), sender, lan.local.getPrefixLength())) continue;
            localReply = true;
            for (String endpoint : OnvifDiscoveryCodec.parseReplies(buffer, response.getLength(), issued, sender)) {
                String host = sender.getHostAddress();
                results.putIfAbsent(host, new Result(host, endpoint));
            }
        }
        if (closed) return Collections.emptyList();
        lan.check(cm);
        if (results.isEmpty()) {
            if (localReply) throw new DiscoveryFailure(R.string.discovery_unrecognized);
            if (lan.vpnActive) throw new DiscoveryFailure(R.string.discovery_vpn_empty);
        }
        return new ArrayList<>(results.values());
    }

    @Override public synchronized void close() {
        closed = true;
        if (socket != null) socket.close();
        socket = null;
    }
}
