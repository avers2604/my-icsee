package myicsee.app.camera;

import android.content.Context;
import android.net.*;
import java.io.IOException;
import java.net.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.*;
import static android.net.NetworkCapabilities.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** No real LAN. One device responds on UDP 34569, another only to the actual query source. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {34, 35})
@SuppressWarnings("deprecation")
public class XmDiscoveryAndroidTest {
    private static final String LOCAL = "192.168.8.12";
    private Context context;
    private Network tunnel, direct;
    private ShadowConnectivityManager networks;

    private Network add(int id, boolean active, String ip) throws Exception {
        NetworkInfo info = ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED, id, 0, true, true);
        Network net = ShadowNetwork.newInstance(id);
        if (active) networks.setActiveNetworkInfo(info);
        networks.addNetwork(net, info);
        NetworkCapabilities caps = ShadowNetworkCapabilities.newInstance();
        shadowOf(caps).addTransportType(TRANSPORT_WIFI);
        if (active) shadowOf(caps).addTransportType(TRANSPORT_VPN);
        networks.setNetworkCapabilities(net, caps);
        LinkProperties props = new LinkProperties();
        props.setLinkAddresses(Collections.singletonList(LinkAddress.class.getConstructor(String.class).newInstance(ip + "/24")));
        networks.setLinkProperties(net, props);
        return net;
    }

    @Before public void setup() throws Exception {
        context = RuntimeEnvironment.getApplication();
        networks = shadowOf(context.getSystemService(ConnectivityManager.class));
        networks.setActiveNetworkInfo(null);
        networks.clearAllNetworks();
        tunnel = add(17, true, "10.8.1.2");
        direct = add(1, false, LOCAL);
    }

    private static class SocketStub extends DatagramSocket {
        final boolean ephemeral;
        final String peer;
        final List<String> destinations = new ArrayList<>();
        boolean replied;
        SocketStub(boolean ephemeral, String peer) throws IOException {
            super((SocketAddress)null);
            this.ephemeral = ephemeral;
            this.peer = peer;
        }
        @Override public void bind(SocketAddress address) {
            InetSocketAddress local = (InetSocketAddress) address;
            assertEquals(ephemeral ? 0 : XmDiscovery.PORT, local.getPort());
            if (ephemeral) assertEquals(LOCAL, local.getAddress().getHostAddress());
            else assertTrue(local.getAddress().isAnyLocalAddress());
        }
        @Override public void send(DatagramPacket query) {
            boolean versionOne = !ephemeral && destinations.size() % 2 == 1;
            assertArrayEquals(XmDiscovery.query(versionOne), query.getData());
            assertEquals(XmDiscovery.PORT, query.getPort());
            destinations.add(query.getAddress().getHostAddress());
        }
        @Override public void receive(DatagramPacket packet) throws IOException {
            ShadowSystemClock.advanceBy(Duration.ofMillis(getSoTimeout()));
            // The camera on the fixed port answers only the version-1 broadcast.
            if (replied || destinations.size() < (ephemeral ? 1 : 2)) throw new SocketTimeoutException();
            byte[] body = ("{\"Ret\":100,\"NetWork.NetCommon\":{\"HostIP\":\"" + peer + "\"}}\n\0")
                    .getBytes(StandardCharsets.UTF_8);
            ByteBuffer.wrap(packet.getData()).order(ByteOrder.LITTLE_ENDIAN)
                    .put((byte)255).put((byte)1).putShort((short)0).putLong(0)
                    .putShort((short)0).putShort((short)1531).putInt(body.length).put(body);
            packet.setLength(20 + body.length);
            packet.setAddress(InetAddress.getByName(peer));
            replied = true;
        }
    }

    private OnvifDiscovery search(SocketStub fixed, SocketStub sender, boolean restrictNetwork) {
        return new OnvifDiscovery(new OnvifDiscovery.SocketProvider() {
            @Override public MulticastSocket open() throws IOException { throw new IOException("No ONVIF"); }
            @Override public DatagramSocket openXm() { return fixed; }
            @Override public DatagramSocket openXmSender() { return sender; }
            @Override public void attach(CameraLan lan, DatagramSocket socket) throws IOException {
                if (restrictNetwork) throw new SocketException("VPN");
                lan.network.bindSocket(socket);
            }
            @Override public boolean routesThrough(InetAddress source, InetAddress destination) {
                assertEquals(LOCAL, source.getHostAddress());
                return "192.168.8.255".equals(destination.getHostAddress());
            }
        });
    }

    @Test(timeout = 15000) public void bothReplyPortsOnWifiWithVpnDefault() throws Exception {
        SocketStub fixed = new SocketStub(false, "192.168.8.22");
        SocketStub sender = new SocketStub(true, "192.168.8.23");
        OnvifDiscovery search = search(fixed, sender, false);
        List<OnvifDiscovery.Result> cameras = search.search(context);
        assertEquals(2, cameras.size());
        assertEquals(2, search.xmVerified);
        assertEquals(6, search.xmRequests);
        assertEquals(2, search.xmReplyHosts);
        assertEquals(Set.of(fixed.peer, sender.peer), Set.of(cameras.get(0).host, cameras.get(1).host));
        assertEquals(List.of("255.255.255.255", "192.168.8.255"), sender.destinations);
        assertEquals(List.of("255.255.255.255", "255.255.255.255",
                "192.168.8.255", "192.168.8.255"), fixed.destinations);
        assertTrue(shadowOf(direct).isSocketBound(sender));
        assertTrue(shadowOf(direct).isSocketBound(fixed));
        assertEquals(0, shadowOf(tunnel).boundSocketCount());
        assertTrue(fixed.isClosed() && sender.isClosed());
    }

    @Test(timeout = 15000) public void deniedLimitedBroadcastDoesNotExposeOtherNetworks() throws Exception {
        SocketStub fixed = new SocketStub(false, "192.168.9.22");
        SocketStub sender = new SocketStub(true, "192.168.8.23");
        OnvifDiscovery search = search(fixed, sender, true);
        List<OnvifDiscovery.Result> cameras = search.search(context);
        assertTrue(search.systemRoute);
        assertEquals(1, cameras.size());
        assertEquals(sender.peer, cameras.get(0).host);
        assertEquals(List.of("192.168.8.255", "192.168.8.255"), sender.destinations);
        assertEquals(Collections.nCopies(4, "192.168.8.255"), fixed.destinations);
        assertEquals(0, shadowOf(tunnel).boundSocketCount());
    }
    @Test(timeout = 15000) public void vpnDefaultDoesNotVetoAddressBoundPrivateBroadcast() throws Exception {
        SocketStub fixed = new SocketStub(false, "192.168.8.22");
        SocketStub sender = new SocketStub(true, "192.168.8.23") {
            @Override public InetAddress getLocalAddress() { return ConnectLan.parsePrivateV4(LOCAL); }
            @Override public void send(DatagramPacket query) {
                assertEquals(XmDiscovery.PORT, query.getPort());
                assertArrayEquals(XmDiscovery.query(destinations.size() % 3 == 2), query.getData());
                destinations.add(query.getAddress().getHostAddress());
            }
        };
        OnvifDiscovery discovery = new OnvifDiscovery(new OnvifDiscovery.SocketProvider() {
            @Override public MulticastSocket open() throws IOException { throw new IOException(); }
            @Override public DatagramSocket openXm() { return fixed; }
            @Override public DatagramSocket openXmSender() { return sender; }
            @Override public void attach(CameraLan lan, DatagramSocket socket) throws IOException {
                throw new SocketException();
            }
            @Override public boolean routesThrough(InetAddress src, InetAddress dst) { return false; }
        });
        assertEquals(1, discovery.search(context).size());
        assertTrue(fixed.destinations.isEmpty());
        assertEquals(Collections.nCopies(6, "192.168.8.255"), sender.destinations);
        assertEquals(1, discovery.xmReplyHosts);
        assertEquals(0, shadowOf(tunnel).boundSocketCount());
    }
}
