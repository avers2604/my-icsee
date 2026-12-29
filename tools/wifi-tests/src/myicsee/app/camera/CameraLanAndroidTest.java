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

    /** Socket with Android's connect API but no underlying network traffic. */
    private static class FakeTcp extends Socket {
        InetAddress local;
        InetSocketAddress remote;
        final java.io.ByteArrayOutputStream request = new java.io.ByteArrayOutputStream();
        final String response;
        FakeTcp(String response) { this.response = response; }
        @Override public void bind(SocketAddress address) { local = ((InetSocketAddress)address).getAddress(); }
        @Override public void connect(SocketAddress address, int timeout) {
            assertTrue(timeout > 0);
            remote = (InetSocketAddress)address;
            assertEquals(PEER, remote.getAddress().getHostAddress());
            assertEquals(8899, remote.getPort());
        }
        @Override public InetAddress getLocalAddress() { return local; }
        @Override public InetAddress getInetAddress() { return remote.getAddress(); }
        @Override public int getPort() { return remote.getPort(); }
        @Override public void setSoTimeout(int millis) {}
        @Override public java.io.OutputStream getOutputStream() { return request; }
        @Override public java.io.InputStream getInputStream() throws IOException {
            if(response == null) throw new SocketTimeoutException();
            return new java.io.ByteArrayInputStream(response.getBytes(StandardCharsets.UTF_8));
        }
        String text() { return new String(request.toByteArray(),StandardCharsets.UTF_8); }
    }

    private static String soap(String body) {
        String xml = "<s:Envelope xmlns:s=\"" + OnvifMediaCodec.SOAP + "\" xmlns:d=\"" + OnvifMediaCodec.DEVICE
                + "\" xmlns:t=\"" + OnvifMediaCodec.TT + "\" xmlns:m=\"" + OnvifMediaCodec.MEDIA
                + "\" xmlns:p=\"" + OnvifMediaCodec.PTZ + "\"><s:Body>" + body + "</s:Body></s:Envelope>";
        return "HTTP/1.1 200 OK\r\nContent-Length: 000000" + xml.getBytes(StandardCharsets.UTF_8).length + "\r\n\r\n" + xml;
    }
    private static final String EMPTY_CAPS = soap("<d:GetCapabilitiesResponse><d:Capabilities/></d:GetCapabilitiesResponse>");
    private static final String MEDIA = soap("<d:GetServicesResponse><d:Service><d:Namespace>" + OnvifMediaCodec.MEDIA +
            "</d:Namespace><d:XAddr>http://0.0.0.0:8899/onvif/media</d:XAddr></d:Service></d:GetServicesResponse>");
    private static final String PROFILES = soap("<m:GetProfilesResponse><m:Profiles token=\"mobile\">" +
            "<t:VideoEncoderConfiguration><t:Encoding>H264</t:Encoding></t:VideoEncoderConfiguration>" +
            "<t:VideoSourceConfiguration><t:SourceToken>lens1</t:SourceToken></t:VideoSourceConfiguration></m:Profiles>" +
            "<m:Profiles token=\"main\"><t:VideoEncoderConfiguration><t:Encoding>H265</t:Encoding></t:VideoEncoderConfiguration>" +
            "<t:VideoSourceConfiguration><t:SourceToken>lens1</t:SourceToken></t:VideoSourceConfiguration>" +
            "<t:PTZConfiguration token=\"motor\"/></m:Profiles></m:GetProfilesResponse>");
    private static final String PTZ = soap("<d:GetCapabilitiesResponse><d:Capabilities><t:PTZ><t:XAddr>http://" + PEER +
            ":8899/onvif/ptz</t:XAddr></t:PTZ></d:Capabilities></d:GetCapabilitiesResponse>");
    private static final String RANGE = "<t:Min>-1</t:Min><t:Max>1</t:Max>";
    private static final String OPTIONS = soap("<p:GetConfigurationOptionsResponse><p:PTZConfigurationOptions>" +
            "<t:Spaces><t:ContinuousPanTiltVelocitySpace><t:URI>" + OnvifMediaCodec.VELOCITY +
            "</t:URI><t:XRange>" + RANGE + "</t:XRange><t:YRange>" + RANGE +
            "</t:YRange></t:ContinuousPanTiltVelocitySpace></t:Spaces></p:PTZConfigurationOptions></p:GetConfigurationOptionsResponse>");

    private OnvifMediaClient simulated(Network direct, List<FakeTcp> calls, String... answers) throws Exception {
        return new OnvifMediaClient(context, new OnvifDiscovery.Result(PEER,"http://" + PEER + ":8899/onvif/device_service"),
                "", "", direct, (ctx, network, peer) -> {
                    assertEquals(direct, network);
                    CameraLan lan = CameraLan.available(ctx, peer);
                    FakeTcp s = new FakeTcp(answers[calls.size()]);
                    calls.add(s);
                    return CameraReachability.open(lan, () -> {
                        // Only the VPN fixture simulates an Android policy refusing Wi-Fi binding.
                        if (lan.vpnActive) throw new SocketException("Explicit bind denied");
                        return s;
                    }, () -> {
                        assertTrue("Unexpected fallback without a VPN", lan.vpnActive);
                        return s;
                    });
                });
    }

    @Test public void searchThenGuestProfilesAndStreamWithVpnAndFailedPhysicalBinding() throws Exception {
        Network tunnel = vpn();
        Network direct = wifi();
        FakeSocket udp = new FakeSocket();
        udp.reply=true;
        OnvifDiscovery search = new OnvifDiscovery(() -> udp);
        assertEquals(PEER,search.search(context).get(0).host);
        assertEquals(direct,CameraLan.requireNetwork(context,search.networkHandle));
        List<FakeTcp> calls = new ArrayList<>();
        String stream=soap("<m:GetStreamUriResponse><m:MediaUri><t:Uri>rtsp://0.0.0.0:554/live</t:Uri></m:MediaUri></m:GetStreamUriResponse>");
        try(OnvifMediaClient client=simulated(direct,calls,EMPTY_CAPS,MEDIA,PROFILES,stream)){
            List<OnvifMediaCodec.Profile> profiles=client.profiles();
            assertEquals(2,profiles.size());
            assertEquals("rtsp://"+PEER+":554/live",client.stream(profiles.get(0)));
        }
        assertEquals(4,calls.size());
        assertTrue(calls.get(1).text().contains("GetServices"));
        assertTrue(calls.get(2).text().startsWith("POST /onvif/media HTTP/1.1"));
        for(FakeTcp tcp:calls){
            assertEquals(LOCAL,tcp.local.getHostAddress());
            assertFalse(tcp.text().contains("UsernameToken"));
            assertTrue(tcp.isClosed());
        }
        assertNull(cm.getBoundNetworkForProcess());
        assertEquals(0,shadowOf(tunnel).boundSocketCount());
    }

    @Test public void permissionAndTimeoutAreDifferentAndDoNotRetry() throws Exception {
        vpn();
        Network direct=wifi();
        List<FakeTcp> calls=new ArrayList<>();
        try(OnvifMediaClient client=simulated(direct,calls,"HTTP/1.1 401 Unauthorized\r\n\r\n")){
            assertThrows(CameraAccessDenied.class,client::profiles);
        }
        assertEquals(1,calls.size());
        calls.clear();
        try(OnvifMediaClient client=simulated(direct,calls,(String)null)){
            assertEquals(R.string.onvif_timeout,assertThrows(OnvifFailure.class,client::profiles).messageRes);
        }
        assertEquals(1,calls.size());
        calls.clear();
        try(OnvifMediaClient client=simulated(direct,calls,EMPTY_CAPS,MEDIA,soap("<d:Bad/>"))){
            assertEquals(R.string.onvif_profiles,assertThrows(OnvifFailure.class,client::profiles).messageRes);
        }
        assertEquals(3,calls.size());
    }

    @Test public void connectionMustStillBeOnTheSelectedLanBeforeSendingAnything() throws Exception {
        vpn();
        Network direct=wifi();
        InetAddress peer=ConnectLan.parsePrivateV4(PEER);
        FakeTcp tcp=new FakeTcp("");
        tcp.local=ConnectLan.parsePrivateV4("10.8.1.2");
        assertThrows(DiscoveryFailure.class,()->CameraReachability.connect(context,direct,tcp,peer,8899,2000));
        assertEquals(0,tcp.request.size());
    }

    @Test public void velocityOnlyCameraUsesMainProfileForSameLensAndAlwaysSendsStop() throws Exception {
        vpn();
        Network direct=wifi();
        for(boolean lost:new boolean[]{false,true}){
            List<FakeTcp> calls=Collections.synchronizedList(new ArrayList<>());
            try(OnvifMediaClient client=simulated(direct,calls,EMPTY_CAPS,MEDIA,PROFILES,PTZ,OPTIONS,
                    soap("<p:GetPresetsResponse/>"),lost?null:soap("<p:ContinuousMoveResponse/>"),soap("<p:StopResponse/>"))){
                client.preparePtz("mobile");
                assertTrue(client.supports(OnvifMediaCodec.Step.PULSE));
                assertFalse(client.supports(OnvifMediaCodec.Step.SMALL));
                if(lost)assertThrows(SocketTimeoutException.class,()->client.move(OnvifMediaCodec.Direction.LEFT,OnvifMediaCodec.Step.PULSE));
                else client.move(OnvifMediaCodec.Direction.LEFT,OnvifMediaCodec.Step.PULSE);
            }
            assertEquals(8,calls.size());
            assertTrue(calls.get(4).text().contains("<tptz:ConfigurationToken>motor"));
            assertTrue(calls.get(6).text().contains("<tptz:ContinuousMove>"));
            assertTrue(calls.get(6).text().contains("<tptz:Timeout>PT1S"));
            assertTrue(calls.get(6).text().contains("<tptz:ProfileToken>main"));
            assertTrue(calls.get(7).text().contains("<tptz:Stop>"));
            assertTrue(calls.get(7).text().contains("<tptz:ProfileToken>main"));
            for(FakeTcp tcp:calls)assertTrue(tcp.isClosed());
        }
    }

    @Test(timeout=15000) public void vpnSystemRouteUsesLimitedThenDirectedBroadcastOnlyOnWifi() throws Exception {
        vpn(); wifi();
        FakeSocket udp=new FakeSocket();
        udp.reply=true;
        FakeXm xm=new FakeXm();
        OnvifDiscovery search=new OnvifDiscovery(new OnvifDiscovery.SocketProvider(){
            @Override public MulticastSocket open(){return udp;}
            @Override public DatagramSocket openXm(){return xm;}
            @Override public void attach(CameraLan lan,DatagramSocket s)throws IOException{throw new SocketException();}
            @Override public boolean routesThrough(InetAddress source,InetAddress dest){
                assertEquals(LOCAL,source.getHostAddress());
                return true;
            }
        });
        assertEquals(2,search.search(context).size());
        assertEquals(1,search.onvifVerified);
        assertEquals(1,search.xmVerified);
        assertTrue(search.systemRoute);
        assertEquals(2,xm.sent);
    }

    @Test public void httpSuccessWithAccessFaultDuringOptionsStopsFurtherCommands() throws Exception {
        vpn();
        Network direct=wifi();
        List<FakeTcp> calls=new ArrayList<>();
        String fault=soap("<s:Fault><s:Code><s:Value>s:Sender</s:Value><s:Subcode>" +
                "<s:Value>ter:NotAuthorized</s:Value></s:Subcode></s:Code></s:Fault>");
        try(OnvifMediaClient client=simulated(direct,calls,EMPTY_CAPS,MEDIA,PROFILES,PTZ,fault)){
            assertThrows(CameraAccessDenied.class,()->client.preparePtz("mobile"));
            assertEquals(5,calls.size());
        }
    }

    @Test public void stopPressedDuringPreparationCancelsUnsentPulse() throws Exception {
        vpn();
        Network direct=wifi();
        List<FakeTcp> calls=new ArrayList<>();
        try(OnvifMediaClient client=simulated(direct,calls,EMPTY_CAPS,MEDIA,PROFILES,PTZ,OPTIONS,
                soap("<p:GetPresetsResponse/>"),null)){
            client.preparePtz("mobile");
            client.armPulse();
            client.endPulse();
            assertThrows(IOException.class,()->client.move(OnvifMediaCodec.Direction.UP,OnvifMediaCodec.Step.PULSE));
            assertEquals(0,calls.get(6).request.size());
        }
    }

    @Test public void savingANewPresetRequestsNoOverwriteThenReadsBackTheConfirmedToken() throws Exception {
        Network direct = wifi();
        List<FakeTcp> calls = new ArrayList<>();
        String empty = soap("<p:GetPresetsResponse/>");
        String saved = soap("<p:SetPresetResponse><p:PresetToken>A</p:PresetToken></p:SetPresetResponse>");
        String updated = soap("<p:GetPresetsResponse><p:Preset token=\"A\">"
                + "<t:Name>Gate</t:Name></p:Preset></p:GetPresetsResponse>");
        try (OnvifMediaClient client = simulated(direct, calls, EMPTY_CAPS, MEDIA, PROFILES, PTZ, OPTIONS,
                empty, empty, saved, updated)) {
            client.preparePtz("mobile", "lens1");
            assertTrue(client.getAllowNewPreset());
            client.createPreset("Gate");
            assertEquals("Gate", client.presets().get(0).name);
            assertThrows(OnvifFailure.Unsupported.class, () -> client.createPreset("Gate"));
        }
        assertEquals(9, calls.size());
        assertTrue(calls.get(6).text().contains("GetPresets"));
        String write = calls.get(7).text();
        assertTrue(write.contains("<tptz:ProfileToken>main</tptz:ProfileToken>"));
        assertTrue(write.contains("<tptz:PresetName>Gate</tptz:PresetName>"));
        assertFalse(write.contains("PresetToken"));
        assertTrue(calls.get(8).text().contains("GetPresets"));
        for (FakeTcp call : calls) assertFalse(call.text().contains("GotoPreset"));
    }

    @Test public void changedLensFailsBeforeQueryingPtzOrSelectingAMotor() throws Exception {
        Network direct = wifi();
        List<FakeTcp> calls = new ArrayList<>();
        try (OnvifMediaClient client = simulated(direct, calls, EMPTY_CAPS, MEDIA, PROFILES)) {
            assertThrows(OnvifFailure.class, () -> client.preparePtz("mobile", "lens2"));
            assertFalse(client.supports(OnvifMediaCodec.Step.PULSE));
        }
        assertEquals(3, calls.size());
    }

    @Test public void heldSpeedIsCheckedFrozenUntilReleaseAndSentOnlyToTheSelectedProfile() throws Exception {
        Network direct = wifi();
        List<FakeTcp> calls = Collections.synchronizedList(new ArrayList<>());
        try (OnvifMediaClient client = simulated(direct, calls, EMPTY_CAPS, MEDIA, PROFILES, PTZ, OPTIONS,
                soap("<p:GetPresetsResponse/>"), soap("<p:ContinuousMoveResponse/>"), soap("<p:StopResponse/>"))) {
            client.preparePtz("mobile", "lens1");
            assertTrue(client.setSpeed(PanSpeed.HIGH));
            client.armHold();
            assertFalse(client.setSpeed(PanSpeed.LOW));
            client.endHold();
            client.armPulse();
            client.move(OnvifMediaCodec.Direction.DOWN, OnvifMediaCodec.Step.PULSE);
        }
        assertTrue(calls.get(6).text().contains("<tptz:ProfileToken>main</tptz:ProfileToken>"));
        assertTrue(calls.get(6).text().contains("x=\"0.0\" y=\"-0.7\""));
        assertTrue(calls.get(7).text().contains("<tptz:Stop>"));
    }

    @Test public void staleTrackingFrameCancelsRelativeMotionBeforeAnyRequestByte() throws Exception {
        Network direct = wifi();
        List<FakeTcp> calls = new ArrayList<>();
        String relative = soap("<p:GetConfigurationOptionsResponse><p:PTZConfigurationOptions>" +
                "<t:Spaces><t:RelativePanTiltTranslationSpace><t:URI>" + OnvifMediaCodec.GENERIC +
                "</t:URI><t:XRange>" + RANGE + "</t:XRange><t:YRange>" + RANGE +
                "</t:YRange></t:RelativePanTiltTranslationSpace></t:Spaces></p:PTZConfigurationOptions></p:GetConfigurationOptionsResponse>");
        try (OnvifMediaClient client = simulated(direct, calls, EMPTY_CAPS, MEDIA, PROFILES, PTZ, relative,
                soap("<p:GetPresetsResponse/>"), null)) {
            client.preparePtz("mobile", "lens1");
            assertTrue(client.supports(OnvifMediaCodec.Step.SMALL));
            client.setAllowRelativeMove(() -> false);
            assertThrows(IOException.class, () ->
                    client.move(OnvifMediaCodec.Direction.UP, OnvifMediaCodec.Step.SMALL));
        }
        assertEquals(7, calls.size());
        assertEquals(0, calls.get(6).request.size());
    }
}
