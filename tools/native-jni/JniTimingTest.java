package myicsee.probe;

import java.nio.ByteBuffer;

/** Independent synthetic reference, not native execution or a timing result. */
public final class JniTimingTest {
    private static byte[] reference(byte[] packed, int count, int pt, long ssrc) {
        if (pt != 96 || ssrc != 7) throw new AssertionError();
        ByteBuffer in = ByteBuffer.wrap(packed), out = ByteBuffer.allocate(count * 16);
        for (int i = 0; i < count; i++) {
            int length = in.getInt(), start = in.position();
            if ((in.get(start + 1) & 127) == pt) {
                out.put((byte)1).put((byte)((in.get(start + 1) & 128) >>> 7));
                out.putShort(in.getShort(start + 2)).putInt(in.getInt(start + 4));
                out.putInt(12).putInt(length - 12);
            } else out.position(out.position() + 16);
            in.position(start + length);
        }
        if (in.hasRemaining()) throw new AssertionError();
        return out.array();
    }
    public static void main(String[] args) {
        for (int size : new int[]{320, 1400, 16384}) for (int group : new int[]{1, 8, 32}) {
            if (!JniTiming.batch(JniTiming.fixtures(size), group, JniTimingTest::reference).equals(JniTiming.expected(size))) throw new AssertionError();
        }
        try {
            JniTiming.batch(JniTiming.fixtures(320), 8, (a,b,c,d) -> new byte[b*16]);
            throw new IllegalStateException("Wrong native output was accepted");
        } catch (AssertionError expected) {}
        try {
            JniTiming.batch(JniTiming.fixtures(320), 64, JniTimingTest::reference);
            throw new IllegalStateException("Unsupported group was accepted");
        } catch (AssertionError expected) {}
        System.out.println("JNI timing harness: nine reference workloads and two rejection checks passed");
    }
}
