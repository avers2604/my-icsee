package myicsee.app.camera;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import myicsee.app.camera.OnvifMediaCodec.Direction;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

/** Deterministic fake camera. Every network event is recorded in wire order. */
public class XmPtzSessionTest {
    private static final class Camera implements XmPtzMove.Link, XmPtzSession.Listener {
        final BlockingQueue<String> events = new LinkedBlockingQueue<>();
        final AtomicInteger logins = new AtomicInteger();
        volatile Exception failure;
        volatile boolean failAck;
        volatile CountDownLatch preflight;

        XmPtzSession open(int idleMs) throws Exception {
            XmPtzSession session = new XmPtzSession(controller -> {
                logins.incrementAndGet();
                controller.connected(this);
            }, this, idleMs);
            session.start();
            session.start();
            expect("ready");
            return session;
        }

        void expect(String... expected) throws InterruptedException {
            for (String event : expected) assertEquals(event, events.poll(5, TimeUnit.SECONDS));
        }

        @Override public void checkNetwork() throws Exception {
            if (preflight != null) {
                events.add("checking");
                if (!preflight.await(2, TimeUnit.SECONDS)) throw new IOException("Timeout");
            }
        }
        @Override public void send(int n, Direction d) { events.add(n + ":" + d); }
        @Override public void acknowledge(int n) throws IOException {
            events.add("ack" + n);
            if (failAck) throw new IOException("Lost response");
        }
        @Override public void ready() { events.add("ready"); }
        @Override public void stopped(boolean acknowledged) { events.add(acknowledged ? "stopped" : "cancelled"); }
        @Override public void ended(Exception error) { failure = error; events.add("ended"); }
    }

    @Test public void twoHoldsAndManualStopReuseOneLoginAndNeverQueueMovement() throws Exception {
        Camera camera = new Camera();
        try (XmPtzSession session = camera.open(15000)) {
            assertTrue(session.press(Direction.LEFT));
            camera.expect("1:LEFT");
            assertFalse(session.press(Direction.UP));
            session.release();
            camera.expect("2:null", "ack1", "ack2", "stopped");
            assertTrue(session.press(Direction.RIGHT));
            camera.expect("3:RIGHT");
            session.stop();
            camera.expect("4:null", "ack3", "ack4", "stopped");
            session.stop();
            camera.expect("5:null", "ack5", "stopped");
            assertTrue(session.press(Direction.DOWN));
            camera.expect("6:DOWN");
        }
        camera.expect("7:null", "ack6", "ack7", "ended");
        assertNull(camera.failure);
        assertEquals(1, camera.logins.get());
    }

    @Test public void fingerUpBeforeDispatchDiscardsStaleMove() throws Exception {
        Camera camera = new Camera();
        camera.preflight = new CountDownLatch(1);
        try (XmPtzSession session = camera.open(15000)) {
            assertTrue(session.press(Direction.UP));
            camera.expect("checking");
            session.release();
            camera.preflight.countDown();
            camera.expect("cancelled");
            session.stop();
            camera.expect("1:null", "ack1", "stopped");
        }
        camera.expect("ended");
        assertNull(camera.failure);
    }

    @Test public void lostAckAfterStopRetiresSocketWithoutReplay() throws Exception {
        Camera camera = new Camera();
        camera.failAck = true;
        try (XmPtzSession session = camera.open(15000)) {
            assertTrue(session.press(Direction.LEFT));
            camera.expect("1:LEFT");
            session.release();
            camera.expect("2:null", "ack1", "ended");
            assertTrue(camera.failure instanceof XmPtzSession.Unconfirmed);
            assertFalse(session.press(Direction.DOWN));
            session.start();
            assertEquals(1, camera.logins.get());
        }
    }

    @Test public void heldButtonHasSingleTimeLimitedMoveAndStop() throws Exception {
        Camera camera = new Camera();
        try (XmPtzSession session = camera.open(15000)) {
            long down = System.nanoTime();
            assertTrue(session.press(Direction.UP));
            camera.expect("1:UP", "2:null", "ack1", "ack2", "stopped");
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - down);
            assertTrue(elapsed >= 2900 && elapsed < 4800);
        }
        camera.expect("ended");
        assertNull(camera.failure);
    }

    @Test public void idleSessionEndsSilentlyWithoutReconnect() throws Exception {
        Camera camera = new Camera();
        XmPtzSession session = camera.open(30);
        camera.expect("ended");
        assertNull(camera.failure);
        assertFalse(session.press(Direction.UP));
        assertEquals(1, camera.logins.get());
    }

    @Test public void pairedStopMatchesDirectionAndSpeed() throws Exception {
        for (Direction direction : Direction.values()) {
            byte[] start = DvripLightingWire.panSession(12, 8, direction);
            byte[] stop = DvripLightingWire.panStop(12, 9, direction);
            JSONObject first = command(start), last = command(stop);
            assertEquals(first.getString("Command"), last.getString("Command"));
            assertEquals(first.getJSONObject("Parameter").getInt("Step"), last.getJSONObject("Parameter").getInt("Step"));
            assertEquals(65535, first.getJSONObject("Parameter").getInt("Preset"));
            assertEquals(-1, last.getJSONObject("Parameter").getInt("Preset"));
        }
    }

    private static JSONObject command(byte[] bytes) throws Exception {
        String body = new String(bytes, 20, bytes.length - 22, java.nio.charset.StandardCharsets.UTF_8);
        return new JSONObject(body).getJSONObject("OPPTZControl");
    }

    @Test public void unnamedPtzRepliesStillCheckSessionCodeAndRequest() throws Exception {
        DvripLightingWire.Frame frame = new DvripLightingWire.Frame(12, 9, 1401, "");
        JSONObject ack = new JSONObject().put("SessionID","0x0000000c").put("Ret",100).put("Name","");
        DvripLightingWire.confirmPan(frame, ack, 12, 9);
        DvripLightingWire.confirmPan(frame, ack.put("Name","OPPTZControl").put("Ret",515), 12, 9);
        assertThrows(IOException.class, () -> DvripLightingWire.confirmPan(frame, ack, 11, 9));
        assertThrows(IOException.class, () -> DvripLightingWire.confirmPan(frame, ack, 12, 8));
        assertThrows(IOException.class, () -> DvripLightingWire.confirmPan(frame, ack.put("Name","Other"), 12, 9));
        assertThrows(IOException.class, () -> DvripLightingWire.confirmPan(frame, ack.put("Name","").put("Ret",205), 12, 9));
        assertFalse(DvripLightingWire.success(DvripLightingWire.returnCode(ack)));
        assertThrows(IOException.class, () -> DvripLightingWire.returnCode(ack.put("Ret",100.5)));
        assertThrows(IOException.class, () -> DvripLightingWire.returnCode(new JSONObject()));
    }

    @Test public void laterPtzPacketsStillRequireExactResponseSequence() throws Exception {
        byte[] raw = DvripLightingWire.panSession(12, 8, Direction.LEFT);
        ByteBuffer packet = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(8, packet.getInt(8));
        packet.putShort(14, (short)DvripLightingWire.PTZ_REPLY);
        assertEquals(8, DvripLightingWire.read(new ByteArrayInputStream(raw), 1401, 8).sequence);
        assertThrows(IOException.class, () -> DvripLightingWire.read(new ByteArrayInputStream(raw), 1401, 7));
        assertThrows(IOException.class, () -> DvripLightingWire.panSession(12, 4096, Direction.LEFT));
        assertThrows(IOException.class, () -> DvripLightingWire.panSession(12, 4097, null));
    }
}
