package myicsee.app.camera;

import android.content.Context;
import android.net.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import myicsee.app.R;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** Isolated Wi-Fi and synthetic TCP peers. No Android or host network traffic. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {34, 35})
@SuppressWarnings("deprecation")
public class OnvifHoldAndroidTest {
    private static final String LOCAL = "192.168.9.12", PEER = "192.168.9.44";
    private static final String ORIGIN = "http://" + PEER + ":8899";
    private static final String DENIED = "HTTP/1.1 401 Unauthorized\r\n\r\n";
    private static final String CAPS = soap("<d:GetCapabilitiesResponse><d:Capabilities><t:PTZ>" +
            "<t:XAddr>" + ORIGIN + "/onvif/motor</t:XAddr></t:PTZ></d:Capabilities></d:GetCapabilitiesResponse>");
    private static final String ACK = soap("<p:ContinuousMoveResponse/>");
    private static final String STOP = soap("<p:StopResponse/>");
    private Context context;
    private Network direct;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final CountDownLatch moving = new CountDownLatch(1);
    private final CountDownLatch stopped = new CountDownLatch(1);
    private final CountDownLatch unblock = new CountDownLatch(1);
    private volatile boolean delayMovementReply;
    private Runnable duringConnect;

    @Before public void setup() throws Exception {
        context = RuntimeEnvironment.getApplication();
        ShadowConnectivityManager cm = shadowOf(context.getSystemService(ConnectivityManager.class));
        cm.setActiveNetworkInfo(null);
        cm.clearAllNetworks();
        NetworkInfo info = ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED, 1, 0, true, true);
        direct = ShadowNetwork.newInstance(1);
        cm.setActiveNetworkInfo(info);
        cm.addNetwork(direct, info);
        NetworkCapabilities caps = ShadowNetworkCapabilities.newInstance();
        shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_WIFI);
        cm.setNetworkCapabilities(direct, caps);
        LinkProperties props = new LinkProperties();
        props.setLinkAddresses(Collections.singletonList(LinkAddress.class.getConstructor(String.class).newInstance(LOCAL + "/24")));
        cm.setLinkProperties(direct, props);
    }

    private static String soap(String body) {
        String xml = "<s:Envelope xmlns:s=\"" + OnvifMediaCodec.SOAP + "\" xmlns:d=\"" + OnvifMediaCodec.DEVICE
                + "\" xmlns:t=\"" + OnvifMediaCodec.TT + "\" xmlns:p=\"" + OnvifMediaCodec.PTZ
                + "\"><s:Body>" + body + "</s:Body></s:Envelope>";
        return "HTTP/1.1 200 OK\r\nContent-Length: " + xml.getBytes(StandardCharsets.UTF_8).length + "\r\n\r\n" + xml;
    }

    private OnvifMediaClient simulated(String... replies) throws Exception {
        return new OnvifMediaClient(context, new OnvifDiscovery.Result(PEER, ORIGIN + "/onvif/device_service"),
                "", "", direct, (ctx, network, peer) -> {
            assertEquals(direct, network);
            assertEquals(PEER, peer.getHostAddress());
            return new Socket() {
                final ByteArrayOutputStream data = new ByteArrayOutputStream();
                @Override public void connect(SocketAddress address, int timeout) {
                    assertEquals(new InetSocketAddress(peer, 8899), address);
                    if (duringConnect != null) duringConnect.run();
                }
                @Override public InetAddress getLocalAddress() { return ConnectLan.parsePrivateV4(LOCAL); }
                @Override public InetAddress getInetAddress() { return peer; }
                @Override public int getPort() { return 8899; }
                @Override public void setSoTimeout(int ms) {}
                @Override public OutputStream getOutputStream() { return data; }
                @Override public InputStream getInputStream() throws IOException {
                    String request = new String(data.toByteArray(), StandardCharsets.UTF_8);
                    String reply = replies[requests.size()];
                    requests.add(request);
                    if (request.contains("<tptz:ContinuousMove>")) {
                        moving.countDown();
                        if (delayMovementReply) {
                            try { assertTrue(unblock.await(6, TimeUnit.SECONDS)); }
                            catch (InterruptedException interrupted) { throw new IOException(interrupted); }
                        }
                    }
                    if (request.contains("<tptz:Stop>")) stopped.countDown();
                    if (reply == null) throw new SocketTimeoutException();
                    return new ByteArrayInputStream(reply.getBytes(StandardCharsets.UTF_8));
                }
            };
        });
    }

    @Test public void livePreparationOnlyFetchesTheServiceAndReleaseDoesNotWaitForMotionReply() throws Exception {
        delayMovementReply = true;
        try (OnvifMediaClient camera = simulated(CAPS, ACK, STOP)) {
            camera.prepareLivePtz("lens-2");
            assertEquals(1, requests.size());
            assertTrue(requests.get(0).contains("<tds:Category>PTZ"));
            assertTrue(camera.manualPtz());
            assertTrue(camera.supports(OnvifMediaCodec.Step.PULSE));
            assertFalse(camera.canTryManualPtz());
            camera.armHold();
            FutureTask<Void> worker = new FutureTask<>(() -> { camera.hold(OnvifMediaCodec.Direction.DOWN); return null; });
            new Thread(worker).start();
            try {
                assertTrue(moving.await(2, TimeUnit.SECONDS));
                camera.endHold();
                camera.endHold();
                assertTrue(stopped.await(2, TimeUnit.SECONDS));
                assertFalse(worker.isDone());
            } finally { unblock.countDown(); }
            worker.get(2, TimeUnit.SECONDS);
            assertFalse(camera.manualPtz());
            assertEquals(3, requests.size());
            assertTrue(requests.get(1).contains("<tptz:Timeout>PT3S"));
            for (String request : requests.subList(1, 3)) {
                assertTrue(request.startsWith("POST /onvif/motor "));
                assertTrue(request.contains("<tptz:ProfileToken>lens-2"));
                assertFalse(request.contains("UsernameToken"));
            }
        }
    }

    @Test public void timeoutRequiresExplicitManualSelectionForExactlyTheOriginalProfile() throws Exception {
        try (OnvifMediaClient camera = simulated(null, null, STOP)) {
            assertEquals(R.string.onvif_timeout, assertThrows(OnvifFailure.class, () -> camera.prepareLivePtz("mobile")).messageRes);
            assertTrue(camera.canTryManualPtz());
            assertThrows(IOException.class, () -> camera.prepareManualPtz("other-lens"));
            camera.prepareManualPtz("mobile");
            assertFalse(camera.canTryManualPtz());
            camera.armHold();
            camera.endHold();
            camera.hold(OnvifMediaCodec.Direction.UP);
            assertEquals(1, requests.size());
            camera.armHold();
            assertThrows(SocketTimeoutException.class, () -> camera.hold(OnvifMediaCodec.Direction.LEFT));
            assertEquals(3, requests.size());
            assertTrue(requests.get(1).startsWith("POST /onvif/ptz_service "));
            assertTrue(requests.get(2).contains("<tptz:Stop>"));
            assertTrue(requests.get(2).contains("<tptz:ProfileToken>mobile"));
        }
    }

    @Test public void deniedServiceCannotActivateManualRoute() throws Exception {
        try (OnvifMediaClient camera = simulated(DENIED)) {
            assertThrows(CameraAccessDenied.class, () -> camera.prepareLivePtz("mobile"));
            assertFalse(camera.canTryManualPtz());
            assertThrows(IOException.class, () -> camera.prepareManualPtz("mobile"));
            assertEquals(1, requests.size());
        }
    }

    @Test public void deniedMovementIsNotRetried() throws Exception {
        try (OnvifMediaClient camera = simulated(CAPS, DENIED)) {
            camera.prepareLivePtz("mobile");
            camera.armHold();
            assertThrows(CameraAccessDenied.class, () -> camera.hold(OnvifMediaCodec.Direction.LEFT));
            camera.endHold();
            assertEquals(2, requests.size());
        }
    }

    @Test public void closingThePanelStillUsesTheIndependentStop() throws Exception {
        delayMovementReply = true;
        OnvifMediaClient camera = simulated(CAPS, ACK, STOP);
        camera.prepareLivePtz("mobile");
        camera.armHold();
        FutureTask<Void> worker = new FutureTask<>(() -> {
            assertThrows(IOException.class, () -> camera.hold(OnvifMediaCodec.Direction.UP));
            return null;
        });
        new Thread(worker).start();
        try {
            assertTrue(moving.await(2, TimeUnit.SECONDS));
            camera.close();
            assertTrue(stopped.await(2, TimeUnit.SECONDS));
        } finally { unblock.countDown(); camera.close(); }
        worker.get(2, TimeUnit.SECONDS);
        assertEquals(3, requests.size());
    }
    @Test public void fingerUpDuringConnectionCannotCauseALateMovement() throws Exception {
        try (OnvifMediaClient camera = simulated(CAPS)) {
            camera.prepareLivePtz("main");
            camera.armHold();
            duringConnect = camera::endHold;
            assertFalse(camera.hold(OnvifMediaCodec.Direction.DOWN));
            assertEquals(1, requests.size());
            assertEquals(1, moving.getCount());
            assertEquals(1, stopped.getCount());
        }
    }

    @Test public void patrolStopUsesTheSameProfileAndRouteEvenAfterPanelCloses() throws Exception {
        OnvifMediaClient camera = simulated(CAPS, STOP);
        camera.prepareLivePtz("motor-2");
        camera.close();
        camera.stopPatrol();
        assertEquals(2, requests.size());
        assertTrue(requests.get(1).contains("<tptz:Stop>"));
        assertTrue(requests.get(1).contains("<tptz:ProfileToken>motor-2"));
        assertTrue(requests.get(1).startsWith("POST /onvif/motor "));
    }
}
