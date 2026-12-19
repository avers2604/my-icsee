package myicsee.app.camera;

import android.content.Context;
import android.net.ConnectivityManager;
import android.os.SystemClock;
import java.io.IOException;
import java.net.*;
import java.util.*;
import myicsee.app.R;

/** Bounded, user-started discovery on one pinned LAN. No address sweep or authentication. */
final class OnvifDiscovery implements AutoCloseable {
    static final int MAX_RESULTS = 16;
    private static final int MAX_PACKETS = 64;
    private static final int DURATION_MS = 6000;
    private static final int[] SEND_AT_MS = {0, 350, 800, 1500, 2300, 3400};
    long networkHandle;
    int responders, xmVerified, onvifVerified, xmRequests, xmReplyHosts;
    boolean vpnActive, xmSent, onvifSent, systemRoute;

    static final class Result {
        final String host, deviceService;
        final boolean needsConfirmation;

        Result(String host, String deviceService) {
            this(host, deviceService, false);
        }

        Result(String host, String deviceService, boolean needsConfirmation) {
            this.needsConfirmation = needsConfirmation;
            this.host = host;
            this.deviceService = deviceService;
        }
    }

    interface SocketProvider {
        MulticastSocket open() throws IOException;
        default void attach(CameraLan lan, DatagramSocket socket) throws IOException {
            lan.network.bindSocket(socket);
        }
        default boolean routesThrough(InetAddress source, InetAddress destination) {
            return WifiRoute.systemSelects(source, destination);
        }
        default DatagramSocket openXm() throws IOException { return null; }
        default DatagramSocket openXmSender() throws IOException { return null; }
    }

    private final SocketProvider sockets;

    OnvifDiscovery() {
        this(new SocketProvider() {
            @Override public MulticastSocket open() throws IOException { return new MulticastSocket(null); }
            @Override public DatagramSocket openXm() throws IOException { return new DatagramSocket(null); }
            @Override public DatagramSocket openXmSender() throws IOException { return new DatagramSocket(null); }
        });
    }

    OnvifDiscovery(SocketProvider sockets) {
        this.sockets = sockets;
    }

    private volatile boolean closed;
    private final List<DatagramSocket> active = new ArrayList<>(3);

    private synchronized boolean own(DatagramSocket next) {
        if (closed) return false;
        active.add(next);
        return true;
    }

    List<Result> search(Context context) throws DiscoveryFailure {
        if (closed) return Collections.emptyList();
        ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        CameraLan lan = null;
        try {
            lan = CameraLan.available(context, null);
            networkHandle = lan.handle();
            vpnActive = lan.vpnActive;
            try (WifiDiscoveryLock ignored = new WifiDiscoveryLock(context);
                 XmSocket xm = openXm(lan, false);
                 XmSocket sender = openXm(lan, true)) {
                MulticastSocket multicast = null;
                try {
                    multicast = openOnvif(lan);
                } catch (IOException | SecurityException unavailable) {
                    if (xm == null && sender == null) throw unavailable;
                }
                try (MulticastSocket udp = multicast) {
                    return exchange(cm, lan, udp, xm, sender);
                }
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
            synchronized (this) { active.clear(); }
        }
    }

    private MulticastSocket openOnvif(CameraLan lan) throws IOException {
        MulticastSocket udp = sockets.open();
        try {
            if (!own(udp)) throw new SocketException("Cancelled");
            InetAddress local = lan.local.ip;
            udp.bind(new InetSocketAddress(local, 0));
            boolean ordinary = lan.systemOnly;
            if (!ordinary) {
                try { sockets.attach(lan, udp); }
                catch (IOException | SecurityException denied) {
                    if (!lan.vpnActive) throw denied;
                    ordinary = true;
                }
            }
            if (ordinary) systemRoute = true;
            try {
                NetworkInterface nic = NetworkInterface.getByInetAddress(local);
                if (nic != null) udp.setNetworkInterface(nic);
            } catch (SocketException | SecurityException ignored) {
                // Source address is already bound. Leave interface selection to Android.
            }
            udp.setTimeToLive(1);
            return udp;
        } catch (IOException | RuntimeException error) {
            udp.close();
            throw error;
        }
    }

    private static final class XmSocket implements AutoCloseable {
        final DatagramSocket udp;
        final boolean system;

        XmSocket(DatagramSocket udp, boolean system) {
            this.udp = udp;
            this.system = system;
        }

        @Override public void close() { udp.close(); }
    }

    // Some devices reply to the request's source port, others always to UDP 34569.
    // Keep a broadcast listener on 34569 and a separate sender on the selected Wi-Fi IP.
    private XmSocket openXm(CameraLan lan, boolean separateSender) {
        DatagramSocket xm = null;
        try {
            xm = separateSender ? sockets.openXmSender() : sockets.openXm();
            if (xm == null) return null;
            xm.setBroadcast(true);
            if (separateSender) {
                xm.bind(new InetSocketAddress(lan.local.ip, 0));
            } else {
                xm.setReuseAddress(true);
                try { xm.bind(new InetSocketAddress(XmDiscovery.PORT)); }
                catch (BindException busy) { xm.bind(new InetSocketAddress(lan.local.ip, 0)); }
            }
            boolean system = lan.systemOnly;
            if (!system) {
                try { sockets.attach(lan, xm); }
                catch (IOException | SecurityException denied) {
                    if (!lan.vpnActive) throw denied;
                    system = true;
                }
            }
            if (system) systemRoute = true;
            if (!own(xm)) { xm.close(); return null; }
            return new XmSocket(xm, system);
        } catch (IOException | SecurityException unavailable) {
            if (xm != null) xm.close();
            return null;
        }
    }

    private boolean sendXm(XmSocket xm, CameraLan lan, boolean directed, boolean versionOne) {
        try {
            byte[] request = XmDiscovery.query(versionOne);
            InetAddress localBroadcast = directed
                    ? WifiRoute.broadcast(lan.local.ip, lan.local.prefix)
                    : InetAddress.getByAddress(new byte[]{-1,-1,-1,-1});
            if (xm.system && !sockets.routesThrough(lan.local.ip, localBroadcast)) {
                // A VPN can change the default source of an unbound route check. The socket
                // pinned to the Wi-Fi address can still use Android's ordinary socket policy.
                // Only try the private broadcast of this exact subnet, never a global broadcast.
                if (!directed || !ConnectLan.privateV4(localBroadcast)
                        || !lan.local.ip.equals(xm.udp.getLocalAddress())) return false;
            }
            xm.udp.send(new DatagramPacket(request, request.length, localBroadcast, XmDiscovery.PORT));
            xmSent = true;
            xmRequests++;
            return true;
        } catch (IOException | SecurityException denied) {
            return false;
        }
    }

    private static DatagramPacket receive(DatagramSocket socket, byte[] buffer, int timeout) throws IOException {
        socket.setSoTimeout(timeout);
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        try {
            socket.receive(packet);
            return packet;
        } catch (SocketTimeoutException wait) {
            return null;
        }
    }

    private List<Result> exchange(ConnectivityManager cm, CameraLan lan, DatagramSocket udp,
                                  XmSocket xm, XmSocket separate)
            throws IOException {
        Map<String, Result> results = new LinkedHashMap<>();
        Set<String> xmHosts = new LinkedHashSet<>(), replies = new HashSet<>(), issued = new HashSet<>();
        Set<String> hints = new LinkedHashSet<>(), xmPeers = new HashSet<>();
        String[] ids = {OnvifDiscoveryCodec.messageId(), OnvifDiscoveryCodec.messageId(), OnvifDiscoveryCodec.messageId()};
        byte[][] probes = {OnvifDiscoveryCodec.probe(ids[0]), OnvifDiscoveryCodec.deviceProbe(ids[1]),
                OnvifDiscoveryCodec.generalProbe(ids[2])};
        InetAddress multicast = InetAddress.getByAddress(new byte[]{(byte)239, (byte)255, (byte)255, (byte)250});
        byte[] buffer = new byte[OnvifDiscoveryCodec.MAX_PACKET + 1];
        long start = SystemClock.elapsedRealtime();
        int sent = 0, packets = 0;
        List<DatagramSocket> listeners = new ArrayList<>(3);
        if (udp != null) listeners.add(udp);
        if (xm != null) listeners.add(xm.udp);
        if (separate != null) listeners.add(separate.udp);
        int turn = 0;
        IOException onvifFailure = udp == null ? new IOException("Multicast unavailable") : null;
        while (!closed && !listeners.isEmpty() && packets < MAX_PACKETS && results.size() < MAX_RESULTS) {
            lan.check(cm);
            long elapsed = SystemClock.elapsedRealtime() - start;
            if (elapsed >= DURATION_MS) break;
            if (sent < SEND_AT_MS.length && elapsed >= SEND_AT_MS[sent]) {
                int index = sent++ % probes.length;
                // One XM request per time slot. Keep 34569 listening for both senders.
                // With both sockets the sequence is Wi-Fi source v0, fixed v0, fixed v1.
                XmSocket target = null;
                if (index == 0) target = separate != null ? separate : xm;
                else if (index == 1 && separate != null) target = xm;
                else if (index == 2 && separate != null) target = xm != null ? xm : separate;
                if (target != null) {
                    boolean directed = sent > probes.length;
                    boolean versionOne = index == 2;
                    boolean delivered = listeners.contains(target.udp)
                            && (sendXm(target, lan, directed, versionOne)
                            || (!directed && sendXm(target, lan, true, versionOne)));
                    if (!delivered && separate != null && separate != target && listeners.contains(separate.udp))
                        sendXm(separate, lan, true, versionOne);
                }
                if (onvifFailure == null) {
                    byte[] request = probes[index];
                    try {
                        udp.send(new DatagramPacket(request, request.length, multicast, 3702));
                        onvifSent = true;
                        issued.add(ids[index]);
                    } catch (IOException | SecurityException denied) {
                        listeners.remove(udp);
                        onvifFailure = new IOException(denied);
                    }
                }
            }
            if (listeners.isEmpty()) break;
            DatagramSocket selected = listeners.get(turn++ % listeners.size());
            boolean fromXm = selected != udp;
            int wait = (int)Math.min(270 / listeners.size(), DURATION_MS - elapsed);
            DatagramPacket response;
            try {
                response = receive(selected, buffer, wait);
            } catch (IOException | SecurityException unavailable) {
                listeners.remove(selected);
                if (!fromXm) onvifFailure = new IOException(unavailable);
                continue;
            }
            if (response == null) continue;
            packets++;
            InetAddress sender = response.getAddress();
            if (fromXm && !xmSent) continue;
            if (!ConnectLan.sameSubnet(lan.local.ip, sender, lan.local.prefix)) continue;
            String host = sender.getHostAddress();
            replies.add(host);
            if (fromXm) {
                xmPeers.add(host);
                if (XmDiscovery.matches(buffer, response.getLength(), sender, hints)) xmHosts.add(host);
                continue;
            }
            for (String endpoint : OnvifDiscoveryCodec.parseReplies(buffer, response.getLength(), issued, sender, ids[2], hints)) {
                if (results.size() >= MAX_RESULTS) break;
                results.putIfAbsent(endpoint, new Result(host, endpoint));
            }
        }
        if (closed) return Collections.emptyList();
        lan.check(cm);
        responders = replies.size();
        xmVerified = xmHosts.size();
        xmReplyHosts = xmPeers.size();
        onvifVerified = (int)results.values().stream().map(r -> r.host).distinct().count();
        for (String host : xmHosts) {
            if (results.size() >= MAX_RESULTS) break;
            if (results.values().stream().noneMatch(r -> r.host.equals(host)))
                results.put(host, new Result(host, ""));
        }
        for (String host : hints) {
            if (results.size() >= MAX_RESULTS) break;
            if (results.values().stream().noneMatch(r -> r.host.equals(host)))
                results.put(host, new Result(host, "", true));
        }
        if (results.isEmpty()) {
            if (onvifFailure != null && !xmSent) throw onvifFailure;
            if (!replies.isEmpty()) throw new DiscoveryFailure(R.string.discovery_unrecognized);
            if (lan.vpnActive) throw new DiscoveryFailure(R.string.discovery_vpn_empty);
        }
        return new ArrayList<>(results.values());
    }

    @Override public synchronized void close() {
        closed = true;
        for (DatagramSocket socket : active) socket.close();
        active.clear();
    }
}
