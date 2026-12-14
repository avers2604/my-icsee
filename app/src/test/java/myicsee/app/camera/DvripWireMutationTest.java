package myicsee.app.camera;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;
import org.junit.Test;
import static org.junit.Assert.*;

/** Exercise the actual legacy binary frame reader and exact-read adapter without a socket. */
public class DvripWireMutationTest {
    private static byte[] fixture() {
        byte[] body = "{\"Ret\":100}\n\u0000".getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(20 + body.length).order(ByteOrder.LITTLE_ENDIAN)
                .put((byte)255).put((byte)1).putShort((short)0).putInt(7).putInt(2)
                .putShort((short)0).putShort((short)DvripLightingWire.READ_REPLY)
                .putInt(body.length).put(body).array();
    }

    @Test public void mutatedFramesRespectHeaderAndReadBounds() throws Exception {
        byte[] seed = fixture();
        DvripLightingWire.Frame baseline = DvripLightingWire.read(
                new ByteArrayInputStream(seed), DvripLightingWire.READ_REPLY, 2);
        assertEquals("{\"Ret\":100}", baseline.json);
        Random random = new Random(1211);
        for (int i = 0; i < 2000; i++) {
            byte[] raw;
            switch (random.nextInt(4)) {
                case 0: raw = Arrays.copyOf(seed, random.nextInt(seed.length + 1)); break;
                case 1: raw = seed.clone(); for (int j = 0; j < 4; j++) raw[random.nextInt(raw.length)] = (byte)random.nextInt(256); break;
                case 2: raw = Arrays.copyOf(seed, seed.length + random.nextInt(64)); break;
                default: raw = new byte[random.nextInt(256)]; random.nextBytes(raw);
            }
            byte[] before = raw.clone();
            ByteArrayInputStream stream = new ByteArrayInputStream(raw) {
                @Override public synchronized int read(byte[] b, int off, int len) {
                    return super.read(b, off, Math.min(3, len));
                }
            };
            try {
                DvripLightingWire.Frame result = DvripLightingWire.read(stream, DvripLightingWire.READ_REPLY, 2);
                ByteBuffer header = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
                int length = header.getInt(16);
                assertTrue(length >= 3 && length <= DvripLightingWire.MAX);
                assertEquals(20 + length, raw.length - stream.available());
                assertEquals(header.getInt(4), result.session);
                assertEquals(2, result.sequence);
                assertEquals(DvripLightingWire.READ_REPLY, result.id);
                assertEquals(0, raw[19 + length]);
                assertTrue(result.json.length() <= DvripLightingWire.MAX);
                assertTrue(result.json.trim().startsWith("{") && result.json.trim().endsWith("}"));
            } catch (IOException rejected) {
                // Invalid input is allowed to be rejected; unexpected runtime failures fail the test.
            }
            assertArrayEquals(before, raw);
        }
    }

    @Test public void oversizedAndNegativeLengthsAreRejected() throws Exception {
        for (int length : new int[]{Integer.MIN_VALUE, -1, 0, 2, DvripLightingWire.MAX + 1, Integer.MAX_VALUE}) {
            byte[] raw = fixture();
            ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).putInt(16, length);
            try {
                DvripLightingWire.read(new ByteArrayInputStream(raw), DvripLightingWire.READ_REPLY, 2);
                fail("Invalid length accepted");
            } catch (IOException expected) {
                // The caller must close the invalid connection.
            }
        }
    }
}
