package myicsee.probe;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Arrays;

/** Synthetic host timing: includes packing, JNI array copies and metadata decoding. */
public final class JniTiming {
    private static final int PACKETS = 64, ROUNDS = 32, SAMPLES = 21, RECORD = 16;
    private static volatile byte[] retained;
    interface Parser { byte[] parse(byte[] packed, int count, int pt, long ssrc); }
    record Result(int accepted, long checksum) {}

    static byte[][] fixtures(int size) {
        byte[][] packets = new byte[PACKETS][12 + size];
        for (int i = 0; i < PACKETS; i++) {
            byte[] raw = packets[i];
            raw[0] = (byte)128;
            raw[1] = (byte)((i % 8 == 0 ? 97 : 96) | (i % 2 == 0 ? 128 : 0));
            ByteBuffer.wrap(raw).putShort(2, (short)i).putInt(4, i * 9000 + 123).putInt(8, 7);
            for (int j = 0; j < size; j++) raw[12 + j] = (byte)(i * 17 + j * 31);
        }
        return packets;
    }

    private static void require(boolean value) {
        if (!value) throw new AssertionError("JNI timing workload mismatch");
    }

    static Result batch(byte[][] packets, int group, Parser parser) {
        require(packets.length == PACKETS && (group == 1 || group == 8 || group == 32));
        int accepted = 0;
        long checksum = 0;
        int packetSize = packets[0].length;
        int packedSize = group * (4 + packetSize);
        require(packedSize <= 1024 * 1024);
        // Reuse one packing allocation per measured batch, but include every packet copy.
        byte[] packed = new byte[packedSize];
        ByteBuffer writer = ByteBuffer.wrap(packed);
        for (int round = 0; round < ROUNDS; round++) {
            for (int start = 0; start < PACKETS; start += group) {
                writer.clear();
                for (int i = start; i < start + group; i++) {
                    require(packets[i].length == packetSize);
                    writer.putInt(packetSize).put(packets[i]);
                }
                byte[] result = parser.parse(packed, group, 96, 7L);
                require(result != null && result.length == group * RECORD);
                ByteBuffer records = ByteBuffer.wrap(result);
                for (int i = start; i < start + group; i++) {
                    int status = Byte.toUnsignedInt(records.get());
                    int marker = Byte.toUnsignedInt(records.get());
                    int seq = Short.toUnsignedInt(records.getShort());
                    long ts = Integer.toUnsignedLong(records.getInt());
                    int offset = records.getInt(), length = records.getInt();
                    if (i % 8 == 0) {
                        require(status == 0 && marker == 0 && seq == 0 && ts == 0 && offset == 0 && length == 0);
                    } else {
                        require(status == 1 && seq == i && ts == i * 9000L + 123 && marker == (i % 2 == 0 ? 1 : 0));
                        require(offset == 12 && length == packetSize - 12 && length >= 2);
                        byte[] raw = packets[i];
                        accepted++;
                        checksum += seq + ts + marker + length + Byte.toUnsignedInt(raw[offset]) + Byte.toUnsignedInt(raw[offset + length - 1]);
                    }
                }
                retained = result;
            }
        }
        return new Result(accepted, checksum);
    }

    static Result expected(int size) {
        long sum = 0;
        for (int i = 0; i < PACKETS; i++) if (i % 8 != 0) {
            sum += i + i * 9000L + 123 + (i % 2 == 0 ? 1 : 0) + size + ((i * 17) & 255) + ((i * 17 + (size - 1) * 31) & 255);
        }
        return new Result(56 * ROUNDS, sum * ROUNDS);
    }

    public static void main(String[] args) {
        require(args.length == 1);
        System.load(Path.of(args[0]).toAbsolutePath().toString());
        for (int size : new int[]{320, 1400, 16384}) {
            byte[][] packets = fixtures(size);
            Result expected = expected(size);
            for (int group : new int[]{1, 8, 32}) {
                for (int i = 0; i < 6; i++) require(batch(packets, group, BatchProbe::parseBatch).equals(expected));
                long[] samples = new long[SAMPLES];
                for (int i = 0; i < SAMPLES; i++) {
                    long start = System.nanoTime();
                    Result actual = batch(packets, group, BatchProbe::parseBatch);
                    samples[i] = System.nanoTime() - start;
                    require(actual.equals(expected) && samples[i] > 0);
                }
                String durations = String.join(",", Arrays.stream(samples).mapToObj(Long::toString).toList());
                System.out.printf("jni-packed-%d\t%d\t%d\t%d\t%d\t%s%n", group, size, PACKETS * ROUNDS, expected.accepted(), expected.checksum(), durations);
            }
        }
        retained = null;
    }
}
