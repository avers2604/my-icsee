package myicsee.app.camera;

import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import java.net.InetAddress;
import myicsee.app.R;

/** Direct camera sockets only. Android and the VPN retain control over access to each network. */
final class CameraLan {
    final Network network;
    final LinkAddress local;
    final boolean vpnActive;

    private CameraLan(Network network, LinkAddress local, boolean vpnActive) {
        this.network = network;
        this.local = local;
        this.vpnActive = vpnActive;
    }

    private static boolean vpn(NetworkCapabilities caps) {
        return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
    }

    private static boolean direct(NetworkCapabilities caps) {
        // VPN capabilities may also advertise the transport of the underlying Wi-Fi.
        return caps != null && isDirect(vpn(caps), caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR));
    }

    static boolean isDirect(boolean vpn, boolean wifi, boolean ethernet, boolean cellular) {
        return !vpn && !cellular && (wifi || ethernet);
    }

    private static LinkAddress address(ConnectivityManager cm, Network network, InetAddress peer) {
        LinkProperties properties = cm.getLinkProperties(network);
        if (properties == null) return null;
        for (LinkAddress link : properties.getLinkAddresses()) {
            InetAddress local = link.getAddress();
            int prefix = link.getPrefixLength();
            if (!ConnectLan.privateV4(local) || prefix < 8 || prefix > 30) continue;
            if (peer == null || ConnectLan.sameSubnet(local, peer, prefix)) return link;
        }
        return null;
    }

    // Synchronous lookup for a user operation, including API 30. Never request a network or
    // change the process route. During a search revalidate the pinned link, not the default.
    @SuppressWarnings("deprecation")
    static CameraLan select(ConnectivityManager cm, InetAddress peer) throws DiscoveryFailure {
        if (cm == null) throw new DiscoveryFailure(R.string.discovery_no_lan);
        Network active = cm.getActiveNetwork();
        NetworkCapabilities caps = active == null ? null : cm.getNetworkCapabilities(active);
        if (direct(caps)) {
            LinkAddress local = address(cm, active, peer);
            if (local == null) throw new DiscoveryFailure(R.string.discovery_no_ipv4);
            return new CameraLan(active, local, false);
        }

        // A VPN, mobile data or an offline Wi-Fi connection may leave Wi-Fi non-default.
        CameraLan match = null;
        boolean sawLan = false;
        for (Network network : cm.getAllNetworks()) {
            if (!direct(cm.getNetworkCapabilities(network))) continue;
            sawLan = true;
            LinkAddress local = address(cm, network, peer);
            if (local == null) continue;
            if (match != null && !match.network.equals(network)) {
                throw new DiscoveryFailure(R.string.discovery_ambiguous);
            }
            match = new CameraLan(network, local, vpn(caps));
        }
        if (match != null) return match;
        if (sawLan) throw new DiscoveryFailure(R.string.discovery_no_ipv4);
        throw new DiscoveryFailure(vpn(caps) ? R.string.discovery_vpn_lan : R.string.discovery_no_lan);
    }

    static Network requireNetwork(android.content.Context context, long handle) throws DiscoveryFailure {
        CameraLan lan = select(context.getSystemService(ConnectivityManager.class), null);
        if (lan.network.getNetworkHandle() != handle) throw new DiscoveryFailure(R.string.discovery_changed);
        return lan.network;
    }

    void check(ConnectivityManager cm) throws DiscoveryFailure {
        LinkProperties properties = cm.getLinkProperties(network);
        if (properties == null || !direct(cm.getNetworkCapabilities(network))
                || !properties.getLinkAddresses().contains(local)) {
            throw new DiscoveryFailure(R.string.discovery_changed);
        }
    }
}
