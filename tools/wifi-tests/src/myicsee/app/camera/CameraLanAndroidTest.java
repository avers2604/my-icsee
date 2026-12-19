package myicsee.app.camera;

import android.content.Context;
import android.net.*;
import java.io.IOException;
import java.net.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import myicsee.app.R;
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

/** No real LAN traffic. Android's network inventory and the UDP peer are both synthetic. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {34, 35})
@SuppressWarnings("deprecation")
public class CameraLanAndroidTest {
    private Context context;
    private ConnectivityManager cm;
    private ShadowConnectivityManager networks;
    private static final String LOCAL = "192.168.8.12";
    private static final String PEER = "192.168.8.22";

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        cm = context.getSystemService(ConnectivityManager.class);
        networks = shadowOf(cm);
        networks.setActiveNetworkInfo(null);
        networks.clearAllNetworks();
    }

    private Network add(int id, boolean active, String ip, int... transports) throws Exception {
        NetworkInfo info = ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED, id, 0, true, true);
        Network net = ShadowNetwork.newInstance(id);
        if (active) networks.setActiveNetworkInfo(info);
        networks.addNetwork(net, info);
        NetworkCapabilities caps = ShadowNetworkCapabilities.newInstance();
        for (int transport : transports) shadowOf(caps).addTransportType(transport);
        networks.setNetworkCapabilities(net, caps);
        LinkProperties props = new LinkProperties();
        LinkAddress address = LinkAddress.class.getConstructor(String.class).newInstance(ip + "/24");
        props.setLinkAddresses(Collections.singletonList(address));
        networks.setLinkProperties(net, props);
        return net;
    }

    private Network vpn() throws Exception {
        return add(17, true, "10.8.1.2", TRANSPORT_VPN, TRANSPORT_WIFI);
    }

    private Network wifi() throws Exception {
        return add(1, false, LOCAL, TRANSPORT_WIFI);
    }

    private CameraProfile camera(String host) {
        return CameraProfile.of(CameraProfile.newId(), "Test", "rtsp://" + host + "/live", "", "");
    }

    @Test public void vpnDefaultSelectsPhysicalWifiForDiscoveryAndMedia() throws Exception {
        Network tunnel = vpn();
        Network direct = wifi();
        assertEquals(tunnel, cm.getActiveNetwork());
        CameraLan lan = CameraLan.select(cm, null);
        assertTrue(lan.vpnActive);
        assertEquals(direct, lan.network);
        assertEquals(LOCAL, lan.local.ip.getHostAddress());
        lan.check(cm);
        assertEquals(direct, CameraReachability.network(context, camera(PEER)));
        assertNull(CameraReachability.network(context, camera("10.8.1.3")));
        assertNull(CameraReachability.network(context, camera("192.168.8.255")));
        assertNull(cm.getBoundNetworkForProcess());
    }

    @Test public void vpnCannotMasqueradeAsWifiAndNoSocketOpens() throws Exception {
        vpn();
        OnvifDiscovery discovery = new OnvifDiscovery(() -> { throw new AssertionError("Unexpected socket"); });
        assertEquals(R.string.discovery_vpn_lan,
                assertThrows(DiscoveryFailure.class, () -> discovery.search(context)).messageRes);
    }

    @Test public void wifiWithoutInternetWorksWhenMobileIsDefault() throws Exception {
        add(0, true, "10.9.9.2", TRANSPORT_CELLULAR);
        assertEquals(R.string.discovery_no_lan,
                assertThrows(DiscoveryFailure.class, () -> CameraLan.select(cm, null)).messageRes);
        assertEquals(wifi(), CameraLan.select(cm, null).network);
        assertNull(CameraReachability.network(context, camera("10.9.9.4")));
    }

    @Test public void noDefaultWorksButAmbiguousNetworksAreNotGuessed() throws Exception {
        Network direct = wifi();
        assertEquals(direct, CameraLan.select(cm, null).network);
        add(9, false, "172.20.8.2", TRANSPORT_ETHERNET);
        assertEquals(R.string.discovery_ambiguous,
                assertThrows(DiscoveryFailure.class, () -> CameraLan.select(cm, null)).messageRes);
        assertEquals(direct, CameraReachability.network(context, camera(PEER)));
    }

    @Test public void existingDirectDefaultIsPreferred() throws Exception {
        wifi();
        Network ethernet = add(9, true, "172.20.8.2", TRANSPORT_ETHERNET);
        assertEquals(ethernet, CameraLan.select(cm, null).network);
        assertNull(CameraReachability.network(context, camera(PEER)));
    }

    @Test public void changedAddressInvalidatesPinnedWifi() throws Exception {
        vpn();
        Network direct = wifi();
        CameraLan selected = CameraLan.select(cm, null);
        networks.setLinkProperties(direct, new LinkProperties());
        assertEquals(R.string.discovery_changed, assertThrows(DiscoveryFailure.class, () -> selected.check(cm)).messageRes);
        assertEquals(R.string.discovery_no_ipv4, assertThrows(DiscoveryFailure.class, () -> CameraLan.select(cm, null)).messageRes);
    }

    private static class FakeSocket extends MulticastSocket {
        final List<String> sent = new ArrayList<>();
        boolean reply;
        InetSocketAddress bound;
        FakeSocket() throws IOException { super(null); }
        @Override public void bind(SocketAddress address) { bound = (InetSocketAddress)address; }
        @Override public void send(DatagramPacket query) throws IOException {
            assertEquals(LOCAL, bound.getAddress().getHostAddress());
            assertEquals(1, getTimeToLive());
            assertEquals("239.255.255.250", query.getAddress().getHostAddress());
            assertEquals(3702, query.getPort());
            sent.add(new String(query.getData(), 0, query.getLength(), StandardCharsets.UTF_8));
        }
        @Override public void receive(DatagramPacket packet) throws IOException {
            ShadowSystemClock.advanceBy(Duration.ofMillis(getSoTimeout()));
            if (!reply || sent.size() != 2) throw new SocketTimeoutException();
            String id = sent.get(1).split("<a:MessageID>")[1].split("</a:MessageID>")[0];
            String response = "<s:Envelope xmlns:s=\"" + OnvifDiscoveryCodec.SOAP + "\" xmlns:a=\"" +
                OnvifDiscoveryCodec.ADDR + "\" xmlns:d=\"" + OnvifDiscoveryCodec.DISC + "\">" +
                "<s:Header><a:RelatesTo>" + id + "</a:RelatesTo><a:Action>" + OnvifDiscoveryCodec.DISC +
                "/ProbeMatches</a:Action></s:Header><s:Body><d:ProbeMatches><d:ProbeMatch>" +
                "<d:XAddrs>http://" + PEER + ":8899/onvif/device_service</d:XAddrs>" +
                "</d:ProbeMatch></d:ProbeMatches></s:Body></s:Envelope>";
            packet.setAddress(InetAddress.getByName(PEER));
            // DatagramSocket.receive fills the existing buffer in place.
            byte[] data = response.getBytes(StandardCharsets.UTF_8);
            System.arraycopy(data, 0, packet.getData(), packet.getOffset(), data.length);
            packet.setLength(data.length);
        }
    }

    @Test(timeout = 15000) public void vpnSearchBindsOnlyWifiAndCollectsDeviceRepliesOnce() throws Exception {
        Network tunnel = vpn();
        Network direct = wifi();
        FakeSocket socket = new FakeSocket();
        socket.reply = true;
        List<OnvifDiscovery.Result> cameras = new OnvifDiscovery(() -> socket).search(context);
        assertEquals(1, cameras.size());
        assertEquals(PEER, cameras.get(0).host);
        assertEquals("http://" + PEER + ":8899/onvif/device_service", cameras.get(0).deviceService);
        assertEquals(6, socket.sent.size());
        assertTrue(socket.sent.get(0).contains("dn:NetworkVideoTransmitter"));
        assertTrue(socket.sent.get(1).contains("tds:Device"));
        assertTrue(shadowOf(direct).isSocketBound(socket));
        assertEquals(0, shadowOf(tunnel).boundSocketCount());
        assertTrue(socket.isClosed());
    }

    private static class FakeXm extends DatagramSocket {
        int sent;
        String peer = "192.168.8.23";
        FakeXm() throws IOException { super((SocketAddress)null); }
        @Override public void bind(SocketAddress address) {
            assertEquals(34569, ((InetSocketAddress)address).getPort());
        }
        @Override public void send(DatagramPacket query) throws IOException {
            assertEquals(sent == 0 ? "255.255.255.255" : "192.168.8.255", query.getAddress().getHostAddress());
            assertEquals(34569, query.getPort());
            assertArrayEquals(XmDiscovery.query(), query.getData());
            sent++;
        }
        @Override public void receive(DatagramPacket packet) throws IOException {
            ShadowSystemClock.advanceBy(Duration.ofMillis(getSoTimeout()));
            byte[] body = ("{\"Ret\":100,\"NetWork.NetCommon\":{\"HostIP\":\"" + peer + "\"}}\n\0")
                    .getBytes(StandardCharsets.UTF_8);
            ByteBuffer.wrap(packet.getData()).order(ByteOrder.LITTLE_ENDIAN)
                    .put((byte)255).put((byte)1).putShort((short)0).putLong(0)
                    .putShort((short)0).putShort((short)1531).putInt(body.length).put(body);
            packet.setLength(20 + body.length);
            packet.setAddress(InetAddress.getByName(peer));
        }
    }

    private static OnvifDiscovery dual(FakeSocket udp, FakeXm xm) {
        return new OnvifDiscovery(new OnvifDiscovery.SocketProvider() {
            @Override public MulticastSocket open() { return udp; }
            @Override public DatagramSocket openXm() { return xm; }
        });
    }

    @Test(timeout = 15000) public void vpnTwoCamerasDifferentProtocolsUseSamePhysicalLan() throws Exception {
        Network tunnel = vpn();
        Network direct = wifi();
        FakeSocket udp = new FakeSocket();
        udp.reply = true;
        FakeXm xm = new FakeXm();
        OnvifDiscovery discovery = dual(udp, xm);
        List<OnvifDiscovery.Result> cameras = discovery.search(context);
        assertEquals(2, cameras.size());
        assertEquals(2, discovery.responders);
        assertEquals(PEER, cameras.get(0).host);
        assertEquals(xm.peer, cameras.get(1).host);
        assertEquals("", cameras.get(1).deviceService);
        assertEquals(direct.getNetworkHandle(), discovery.networkHandle);
        assertEquals(direct, CameraLan.requireNetwork(context, discovery.networkHandle));
        assertEquals(6, udp.sent.size());
        assertFalse(udp.sent.get(2).contains("d:Types"));
        assertEquals(2, xm.sent);
        assertTrue(discovery.xmSent && discovery.vpnActive);
        assertTrue(shadowOf(direct).isSocketBound(udp));
        assertTrue(shadowOf(direct).isSocketBound(xm));
        assertEquals(0, shadowOf(tunnel).boundSocketCount());
        assertTrue(udp.isClosed() && xm.isClosed());
    }

    @Test(timeout = 15000) public void preferOnvifWhenBothDiscoverTheSameHost() throws Exception {
        wifi();
        FakeSocket udp = new FakeSocket();
        udp.reply = true;
        FakeXm xm = new FakeXm();
        xm.peer = PEER;
        List<OnvifDiscovery.Result> found = dual(udp, xm).search(context);
        assertEquals(1, found.size());
        assertEquals("http://" + PEER + ":8899/onvif/device_service", found.get(0).deviceService);
    }

    @Test(timeout = 15000) public void unavailableBroadcastDoesNotDiscardOnvif() throws Exception {
        vpn();
        wifi();
        FakeSocket udp = new FakeSocket();
        udp.reply = true;
        FakeXm xm = new FakeXm() {
            @Override public void send(DatagramPacket query) { throw new SecurityException("blocked"); }
        };
        OnvifDiscovery discovery = dual(udp, xm);
        assertEquals(PEER, discovery.search(context).get(0).host);
        assertFalse(discovery.xmSent);
        assertTrue(xm.isClosed());
    }

    @Test(timeout = 15000) public void xmStillWorksWhenMulticastCannotBind() throws Exception {
        vpn();
        wifi();
        FakeSocket udp = new FakeSocket() {
            @Override public void bind(SocketAddress address) { throw new SecurityException("blocked"); }
        };
        FakeXm xm = new FakeXm();
        OnvifDiscovery discovery = dual(udp, xm);
        assertEquals(xm.peer, discovery.search(context).get(0).host);
        assertTrue(discovery.xmSent);
        assertFalse(discovery.onvifSent);
        assertTrue(udp.isClosed() && xm.isClosed());
    }

    @Test(timeout = 15000) public void deniedExplicitBindingStillUsesSourceBoundDiscoveryWithVpn() throws Exception {
        Network tunnel = vpn();
        wifi();
        FakeSocket udp = new FakeSocket();
        udp.reply = true;
        OnvifDiscovery discovery = new OnvifDiscovery(new OnvifDiscovery.SocketProvider() {
            @Override public MulticastSocket open() { return udp; }
            @Override public void attach(CameraLan lan, DatagramSocket socket) throws IOException {
                throw new SocketException("explicit binding not available");
            }
        });
        assertEquals(PEER, discovery.search(context).get(0).host);
        assertTrue(discovery.systemRoute);
        assertEquals(LOCAL, udp.bound.getAddress().getHostAddress());
        assertEquals(0, shadowOf(tunnel).boundSocketCount());
        assertTrue(udp.isClosed());
    }

    @Test public void blockedSocketStopsAndReportsVpnHint() throws Exception {
        vpn();
        wifi();
        FakeSocket socket = new FakeSocket() {
            @Override public void send(DatagramPacket query) { throw new SecurityException("blocked"); }
        };
        assertEquals(R.string.discovery_vpn_socket, assertThrows(DiscoveryFailure.class,
                () -> new OnvifDiscovery(() -> socket).search(context)).messageRes);
        assertTrue(socket.isClosed());
    }

    @Test(timeout = 15000) public void vpnSilenceHasDistinctFeedback() throws Exception {
        vpn();
        wifi();
        FakeSocket socket = new FakeSocket();
        assertEquals(R.string.discovery_vpn_empty, assertThrows(DiscoveryFailure.class,
                () -> new OnvifDiscovery(() -> socket).search(context)).messageRes);
        assertEquals(6, socket.sent.size());
        assertTrue(socket.isClosed());
    }

    @Test(timeout = 15000) public void networkLossDuringExchangeDiscardsResults() throws Exception {
        vpn();
        Network direct = wifi();
        FakeSocket socket = new FakeSocket() {
            @Override public void receive(DatagramPacket packet) throws IOException {
                super.receive(packet);
                networks.setLinkProperties(direct, new LinkProperties());
            }
        };
        socket.reply = true;
        assertEquals(R.string.discovery_changed, assertThrows(DiscoveryFailure.class,
                () -> new OnvifDiscovery(() -> socket).search(context)).messageRes);
        assertEquals(2, socket.sent.size());
        assertTrue(socket.isClosed());
    }

    @Test(timeout = 15000) public void cancellationDuringReceiveStopsRetries() throws Exception {
        vpn();
        wifi();
        OnvifDiscovery[] session = new OnvifDiscovery[1];
        FakeSocket socket = new FakeSocket() {
            @Override public void receive(DatagramPacket packet) throws IOException {
                session[0].close();
                throw new SocketException("closed");
            }
        };
        session[0] = new OnvifDiscovery(() -> socket);
        assertTrue(session[0].search(context).isEmpty());
        assertEquals(1, socket.sent.size());
        assertTrue(socket.isClosed());
    }
}
