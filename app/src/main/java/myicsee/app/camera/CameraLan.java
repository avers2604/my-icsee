package myicsee.app.camera;

import android.content.Context;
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
    final WifiRoute local;
    final boolean systemOnly;
    private final LinkAddress link;
    final boolean vpnActive;

    private CameraLan(Network network, LinkAddress local, boolean vpnActive) {
        this.network = network;
        this.local = new WifiRoute(local.getAddress(), local.getPrefixLength(), -1);
        this.link = local;
        this.systemOnly = false;
        this.vpnActive = vpnActive;
    }

    // The active network identifies the current session only. Never bind a camera socket to the VPN.
    private CameraLan(Network anchor, WifiRoute wifi) {
        network = anchor;
        local = wifi;
        link = null;
        systemOnly = true;
        vpnActive = true;
    }

    static CameraLan available(Context context, InetAddress peer) throws DiscoveryFailure {
        ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        try {
            return select(cm, peer);
        } catch (DiscoveryFailure failure) {
            if (cm == null || (failure.messageRes != R.string.discovery_vpn_lan
                    && failure.messageRes != R.string.discovery_no_ipv4)) throw failure;
            Network anchor = cm.getActiveNetwork();
            NetworkCapabilities caps = anchor == null ? null : cm.getNetworkCapabilities(anchor);
            if (!vpn(caps)) throw failure;
            WifiRoute route = WifiRoute.find(context, caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI));
            if (route == null || (peer != null && !ConnectLan.sameSubnet(route.ip, peer, route.prefix))) throw failure;
            return new CameraLan(anchor, route);
        }
    }

    long handle() {
        if (!systemOnly) return network.getNetworkHandle();
        return network.getNetworkHandle() ^ ((long)local.index << 32) ^ local.ip.hashCode() ^ local.prefix;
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
        CameraLan lan = available(context, null);
        if (lan.handle() != handle) throw new DiscoveryFailure(R.string.discovery_changed);
        return lan.network;
    }

    void check(ConnectivityManager cm) throws DiscoveryFailure {
        if (systemOnly) {
            if (!network.equals(cm.getActiveNetwork()) || !vpn(cm.getNetworkCapabilities(network)) || !local.present())
                throw new DiscoveryFailure(R.string.discovery_changed);
            return;
        }
        LinkProperties properties = cm.getLinkProperties(network);
        if (properties == null || !direct(cm.getNetworkCapabilities(network))
                || !properties.getLinkAddresses().contains(link)) {
            throw new DiscoveryFailure(R.string.discovery_changed);
        }
    }
}
