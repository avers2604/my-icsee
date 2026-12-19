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
    int responders, xmVerified, onvifVerified;
    boolean vpnActive, xmSent, onvifSent, systemRoute;
    private boolean xmSystem;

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
    }

    private final SocketProvider sockets;

    OnvifDiscovery() {
        this(new SocketProvider() {
            @Override public MulticastSocket open() throws IOException { return new MulticastSocket(null); }
            @Override public DatagramSocket openXm() throws IOException { return new DatagramSocket(null); }
        });
    }

    OnvifDiscovery(SocketProvider sockets) {
        this.sockets = sockets;
    }

    private volatile boolean closed;
    private DatagramSocket socket, xmSocket;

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
            lan = CameraLan.available(context, null);
            networkHandle = lan.handle();
            vpnActive = lan.vpnActive;
            try (WifiDiscoveryLock ignored = new WifiDiscoveryLock(context);
                 DatagramSocket xm = openXm(lan)) {
                MulticastSocket multicast = null;
                try {
                    multicast = openOnvif(lan);
                } catch (IOException | SecurityException unavailable) {
                    if (xm == null) throw unavailable;
                }
                try (MulticastSocket udp = multicast) {
                    return exchange(cm, lan, udp, xm);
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
            synchronized (this) { socket = null; xmSocket = null; }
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

    private DatagramSocket openXm(CameraLan lan) {
        DatagramSocket xm = null;
        try {
            xm = sockets.openXm();
            if (xm == null) return null;
            xm.setReuseAddress(true);
            xm.setBroadcast(true);
            try { xm.bind(new InetSocketAddress(XmDiscovery.PORT)); }
            catch (BindException busy) { xm.bind(new InetSocketAddress(lan.local.ip, 0)); }
            xmSystem = lan.systemOnly;
            if (!xmSystem) {
                try { sockets.attach(lan, xm); }
                catch (IOException | SecurityException denied) {
                    if (!lan.vpnActive) throw denied;
                    xmSystem = true;
                }
            }
            if (xmSystem) systemRoute = true;
            synchronized (this) {
                if (closed) { xm.close(); return null; }
                xmSocket = xm;
            }
            return xm;
        } catch (IOException | SecurityException unavailable) {
            if (xm != null) xm.close();
            return null;
        }
    }

    private boolean sendXm(DatagramSocket xm, CameraLan lan, boolean directed) {
        try {
            byte[] request = XmDiscovery.query();
            InetAddress localBroadcast = directed
                    ? WifiRoute.broadcast(lan.local.ip, lan.local.prefix)
                    : InetAddress.getByAddress(new byte[]{-1,-1,-1,-1});
            if (xmSystem && !sockets.routesThrough(lan.local.ip, localBroadcast)) return false;
            xm.send(new DatagramPacket(request, request.length, localBroadcast, XmDiscovery.PORT));
            xmSent = true;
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

    private List<Result> exchange(ConnectivityManager cm, CameraLan lan, DatagramSocket udp, DatagramSocket xm)
            throws IOException {
        Map<String, Result> results = new LinkedHashMap<>();
        Set<String> xmHosts = new LinkedHashSet<>(), replies = new HashSet<>(), issued = new HashSet<>();
        Set<String> hints = new LinkedHashSet<>();
        String[] ids = {OnvifDiscoveryCodec.messageId(), OnvifDiscoveryCodec.messageId(), OnvifDiscoveryCodec.messageId()};
        byte[][] probes = {OnvifDiscoveryCodec.probe(ids[0]), OnvifDiscoveryCodec.deviceProbe(ids[1]),
                OnvifDiscoveryCodec.generalProbe(ids[2])};
        InetAddress multicast = InetAddress.getByAddress(new byte[]{(byte)239, (byte)255, (byte)255, (byte)250});
        byte[] buffer = new byte[OnvifDiscoveryCodec.MAX_PACKET + 1];
        long start = SystemClock.elapsedRealtime();
        int sent = 0, packets = 0;
        boolean listenXm = xm != null, xmTurn = false;
        IOException onvifFailure = udp == null ? new IOException("Multicast unavailable") : null;
        while (!closed && packets < MAX_PACKETS && results.size() < MAX_RESULTS) {
            lan.check(cm);
            long elapsed = SystemClock.elapsedRealtime() - start;
            if (elapsed >= DURATION_MS) break;
            if (sent < SEND_AT_MS.length && elapsed >= SEND_AT_MS[sent]) {
                int index = sent++ % probes.length;
                if (listenXm && index == 0) {
                    boolean directed = sent > 1;
                    boolean sentXm = sendXm(xm, lan, directed);
                    if (!sentXm && !directed) sentXm = sendXm(xm, lan, true);
                    if (!sentXm && !xmSent) listenXm = false;
                }
                if (onvifFailure == null) {
                    byte[] request = probes[index];
                    try {
                        udp.send(new DatagramPacket(request, request.length, multicast, 3702));
                        onvifSent = true;
                        issued.add(ids[index]);
                    } catch (IOException | SecurityException denied) {
                        onvifFailure = new IOException(denied);
                    }
                }
            }
            if (!listenXm && onvifFailure != null) break;
            boolean fromXm = listenXm && (onvifFailure != null || xmTurn);
            xmTurn = !xmTurn;
            int wait = (int)Math.min(listenXm ? 130 : 300, DURATION_MS - elapsed);
            DatagramPacket response;
            try {
                response = receive(fromXm ? xm : udp, buffer, wait);
            } catch (IOException | SecurityException unavailable) {
                if (fromXm) listenXm = false;
                else onvifFailure = new IOException(unavailable);
                continue;
            }
            if (response == null) continue;
            packets++;
            InetAddress sender = response.getAddress();
            if (!ConnectLan.sameSubnet(lan.local.ip, sender, lan.local.prefix)) continue;
            String host = sender.getHostAddress();
            replies.add(host);
            if (fromXm) {
                if (XmDiscovery.matches(buffer, response.getLength(), sender)) xmHosts.add(host);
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
        if (socket != null) socket.close();
        if (xmSocket != null) xmSocket.close();
        socket = null;
        xmSocket = null;
    }
}
