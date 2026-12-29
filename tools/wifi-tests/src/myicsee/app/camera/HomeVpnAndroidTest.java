package myicsee.app.camera;

import android.content.Context;
import android.net.*;
import java.io.IOException;
import java.net.*;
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

/** No real LAN traffic. Only synthetic VPN, mobile and Wi-Fi network metadata. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {34, 35})
@SuppressWarnings("deprecation")
public class HomeVpnAndroidTest {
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

    private void route(Network net, String prefix, int type) throws Exception {
        LinkProperties props = new LinkProperties();
        props.setInterfaceName("tun7");
        props.setLinkAddresses(Collections.singletonList(LinkAddress.class.getConstructor(String.class)
                .newInstance("100.72.33.15/32")));
        IpPrefix dst = IpPrefix.class.getConstructor(String.class).newInstance(prefix);
        RouteInfo info = RouteInfo.class.getConstructor(IpPrefix.class, InetAddress.class, String.class, int.class)
                .newInstance(dst, null, "tun7", type);
        props.addRoute(info);
        networks.setLinkProperties(net, props);
    }

    private CameraProfile saved() {
        return CameraProfile.of(CameraProfile.newId(), "Test", "rtsp://" + PEER + "/live", "", "");
    }

    @Test public void onlySelectedCameraUsesApprovedTunnel() throws Exception {
        Network vpn = add(17, true, "10.8.1.2", TRANSPORT_VPN, TRANSPORT_CELLULAR);
        Network wifi = add(1, false, LOCAL, TRANSPORT_WIFI);
        InetAddress peer = InetAddress.getByName(PEER);
        route(vpn, "192.168.8.0/24", RouteInfo.RTN_UNICAST);
        CameraProfile one = saved(), two = saved();
        HomeVpn policy = HomeVpn.INSTANCE;
        assertEquals(wifi, CameraReachability.network(context, one));
        HomeVpn.Pin pin = policy.candidate(context, peer);
        assertNotNull(pin);
        assertTrue(policy.confirm(context, one.id, peer, pin));
        try {
            assertEquals(vpn, CameraReachability.network(context, one));
            assertEquals(wifi, CameraReachability.network(context, two));
            assertEquals(wifi, CameraLan.available(context, null).network);
            CameraLan remote = CameraLan.Companion.endpoint(context, peer, one.id);
            assertTrue(remote.getRemote());
            assertThrows(IOException.class, () -> CameraReachability.open(remote,
                    () -> { throw new IOException("VPN bind rejected"); },
                    () -> { throw new AssertionError("unexpected default socket"); }));
            route(vpn, "0.0.0.0/0", RouteInfo.RTN_UNICAST);
            assertNull(CameraReachability.network(context, one));
            assertTrue(policy.selected(context, one.id));
            route(vpn, "192.168.8.0/24", RouteInfo.RTN_UNICAST);
            assertNull(CameraReachability.network(context, one));
        } finally {
            assertTrue(policy.local(context, one.id));
        }
        assertEquals(wifi, CameraReachability.network(context, one));
    }

    @Test public void onlyVpnWithAnExplicitRouteCanBeConfirmed() throws Exception {
        Network vpn = add(17, true, "10.8.1.2", TRANSPORT_VPN, TRANSPORT_CELLULAR);
        InetAddress peer = InetAddress.getByName(PEER);
        HomeVpn policy = HomeVpn.INSTANCE;
        route(vpn, "0.0.0.0/0", RouteInfo.RTN_UNICAST);
        assertNull(policy.candidate(context, peer));
        route(vpn, "192.168.8.0/24", RouteInfo.RTN_UNREACHABLE);
        assertNull(policy.candidate(context, peer));
        route(vpn, PEER + "/32", RouteInfo.RTN_UNICAST);
        HomeVpn.Pin pin = policy.candidate(context, peer);
        assertNotNull(pin);
        assertFalse(policy.confirm(context, saved().id, InetAddress.getByName(LOCAL), pin));
        add(1, true, LOCAL, TRANSPORT_WIFI);
        assertFalse(policy.confirm(context, saved().id, peer, pin));
    }

    @Test public void pairedModeCanLoseHomeWifiButNeverAdoptsAnUnapprovedLookalike() throws Exception {
        Network vpn = add(17, true, "10.8.1.2", TRANSPORT_VPN, TRANSPORT_CELLULAR);
        Network wifi = add(1, false, LOCAL, TRANSPORT_WIFI);
        InetAddress peer = InetAddress.getByName(PEER);
        route(vpn, "192.168.8.0/24", RouteInfo.RTN_UNICAST);
        CameraProfile one = saved();
        PairedRoutes pair = PairedRoutes.INSTANCE;
        HomeVpn policy = HomeVpn.INSTANCE;
        assertTrue(pair.approve(context, one.id, pair.visible(context, peer), policy.candidate(context, peer)));
        try {
            assertEquals(wifi, CameraReachability.network(context, one));
            assertTrue(CameraLan.Companion.endpoint(context, peer, one.id).getRequireBinding());
            networks.removeNetwork(wifi);
            assertEquals(vpn, CameraReachability.network(context, one));
            Network untrusted = add(2, false, LOCAL, TRANSPORT_WIFI);
            assertNotEquals(untrusted, CameraReachability.network(context, one));
            assertEquals(vpn, CameraReachability.network(context, one));
            route(vpn, "0.0.0.0/0", RouteInfo.RTN_UNICAST);
            assertNull(CameraReachability.network(context, one));
        } finally {
            assertTrue(policy.local(context, one.id));
        }
        assertFalse(pair.enabled(context, one.id));
    }

    @Test public void pairingFailsIfHomeLinkChangesWhileConfirmationIsOpen() throws Exception {
        Network vpn = add(17, true, "10.8.1.2", TRANSPORT_VPN, TRANSPORT_CELLULAR);
        Network wifi = add(1, false, LOCAL, TRANSPORT_WIFI);
        InetAddress peer = InetAddress.getByName(PEER);
        route(vpn, PEER + "/32", RouteInfo.RTN_UNICAST);
        PairedRoutes pair = PairedRoutes.INSTANCE;
        CameraProfile camera = saved();
        PairedRoutes.Local shown = pair.visible(context, peer);
        assertNotNull(shown);
        networks.removeNetwork(wifi);
        add(2, false, LOCAL, TRANSPORT_WIFI);
        assertFalse(pair.approve(context, camera.id, shown, HomeVpn.INSTANCE.candidate(context, peer)));
        assertFalse(HomeVpn.INSTANCE.selected(context, camera.id));
    }
}
