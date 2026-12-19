package myicsee.app.camera;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import static myicsee.app.camera.OnvifMediaCodec.*;
import static org.junit.Assert.*;

public class OnvifHoldTest {
    private static byte[] soap(String body) {
        return ("<s:Envelope xmlns:s=\"" + SOAP + "\" xmlns:p=\"" + PTZ + "\" xmlns:t=\"" +
                TT + "\"><s:Body>" + body + "</s:Body></s:Envelope>").getBytes(StandardCharsets.UTF_8);
    }

    @Test public void continuousMotionHasBothADeviceDeadlineAndTypedAcknowledgement() throws Exception {
        assertEquals(PTZ + "/ContinuousMove", action(Operation.HOLD));
        for (Direction direction : Direction.values()) {
            String body = new String(request(Operation.HOLD, "lens-2", "", "", null, direction, Step.PULSE),
                    StandardCharsets.UTF_8);
            assertTrue(body.contains("<tptz:ContinuousMove>"));
            assertTrue(body.contains("<tptz:ProfileToken>lens-2</tptz:ProfileToken>"));
            assertTrue(body.contains("<tptz:Timeout>PT3S</tptz:Timeout>"));
            assertFalse(body.contains("UsernameToken"));
            assertTrue(body.contains(switch (direction) {
                case UP -> "x=\"0.0\" y=\"0.4\"";
                case DOWN -> "x=\"0.0\" y=\"-0.4\"";
                case LEFT -> "x=\"-0.4\" y=\"0.0\"";
                case RIGHT -> "x=\"0.4\" y=\"0.0\"";
            }));
        }
        acknowledged(soap("<p:ContinuousMoveResponse/>"), Operation.HOLD);
        assertThrows(IOException.class, () -> acknowledged(soap("<p:StopResponse/>"), Operation.HOLD));
        assertThrows(IOException.class, () -> request(Operation.HOLD, "", "", "", null, Direction.UP, Step.PULSE));
        assertThrows(IOException.class, () -> request(Operation.HOLD, "lens", "", "", null, Direction.UP, Step.SMALL));
    }

    @Test public void cameraTimeoutRangeAppliesToTheActualHoldRequest() throws Exception {
        String range = "<t:Min>-1</t:Min><t:Max>1</t:Max>";
        String options = "<p:GetConfigurationOptionsResponse><p:PTZConfigurationOptions><t:Spaces>" +
                "<t:ContinuousPanTiltVelocitySpace><t:URI>" + VELOCITY + "</t:URI><t:XRange>" + range +
                "</t:XRange><t:YRange>" + range + "</t:YRange></t:ContinuousPanTiltVelocitySpace></t:Spaces>" +
                "<t:PTZTimeout><t:Min>PT1S</t:Min><t:Max>PT2S</t:Max></t:PTZTimeout>" +
                "</p:PTZConfigurationOptions></p:GetConfigurationOptionsResponse>";
        assertTrue(pulseSupported(soap(options)));
        assertFalse(holdSupported(soap(options)));
        assertTrue(holdSupported(soap(options.replace("PT2S", "PT3S"))));
    }

    @Test public void releaseStopsImmediatelyOnceAndCannotRemoveTheHardLimit() throws Exception {
        AtomicInteger count = new AtomicInteger();
        CountDownLatch stopped = new CountDownLatch(1);
        PtzPulse task = new PtzPulse(() -> { count.incrementAndGet(); stopped.countDown(); }, 3000);
        task.sent();
        assertFalse(stopped.await(300, TimeUnit.MILLISECONDS));
        task.cancelWait();
        task.cancelWait();
        assertTrue(stopped.await(1, TimeUnit.SECONDS));
        task.await();
        assertEquals(1, count.get());
        assertThrows(IllegalArgumentException.class, () -> new PtzPulse(count::incrementAndGet, 3001));
        assertThrows(IllegalArgumentException.class, () -> new PtzPulse(count::incrementAndGet, 0));
        PtzPulse lostRelease = new PtzPulse(count::incrementAndGet, 50);
        lostRelease.sent();
        lostRelease.await();
        assertEquals(2, count.get());
    }

    @Test public void manualRouteCannotChangeTheAuthorizedOrigin() {
        InetAddress peer = ConnectLan.parsePrivateV4("192.168.9.44");
        String origin = "https://192.168.9.44:8899";
        assertEquals(origin + "/onvif/ptz_service", manualPtzEndpoint(origin + "/onvif/device_service", peer));
        assertEquals(origin + "/onvif/ptz_service", manualPtzEndpoint(origin + "/onvif/device_service/", peer));
        assertNull(manualPtzEndpoint("https://192.168.9.45:8899/onvif/device_service", peer));
        assertNull(manualPtzEndpoint(origin + "/foo", peer));
        assertNull(manualPtzEndpoint(origin + "/onvif/device_service?proxy=1", peer));
    }
}
