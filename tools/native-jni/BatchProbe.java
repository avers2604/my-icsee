package myicsee.probe;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

/** Host JVM only. No Android app or camera data. */
public final class BatchProbe {
    private static final int LIMIT = 1024 * 1024;
    private static final int RECORD = 16;
    private static native byte[] parseBatch(byte[] packed, int count, int pt, long ssrc);
    private record Case(int pt, long ssrc, byte[] raw, String expected) {}
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("JNI batch invariant failed");
    }
    private static int verify(List<Case> cases) throws IOException {
        var packed = new ByteArrayOutputStream();
        var out = new DataOutputStream(packed);
        for (Case row : cases) {
            check(row.pt == cases.get(0).pt && row.ssrc == cases.get(0).ssrc);
            out.writeInt(row.raw.length); out.write(row.raw);
        }
        check(packed.size() <= LIMIT);
        byte[] response = parseBatch(packed.toByteArray(), cases.size(), cases.get(0).pt, cases.get(0).ssrc);
        check(response != null && response.length == cases.size() * RECORD);
        var records = ByteBuffer.wrap(response);
        int accepted = 0;
        for (Case row : cases) {
            int status = Byte.toUnsignedInt(records.get());
            int marker = Byte.toUnsignedInt(records.get());
            int seq = Short.toUnsignedInt(records.getShort());
            long timestamp = Integer.toUnsignedLong(records.getInt());
            int offset = records.getInt(), length = records.getInt();
            if (row.expected.equals("reject")) {
                check(status == 0 && marker == 0 && seq == 0 && timestamp == 0 && offset == 0 && length == 0);
            } else {
                String[] expected = row.expected.split(",", -1);
                check(expected.length == 4 && status == 1 && marker == Integer.parseInt(expected[2]));
                check(seq == Integer.parseInt(expected[0]) && timestamp == Long.parseLong(expected[1]));
                check(offset >= 12 && length >= 2 && offset <= row.raw.length && length <= row.raw.length - offset);
                check(Arrays.equals(Arrays.copyOfRange(row.raw, offset, offset + length), HexFormat.of().parseHex(expected[3])));
                accepted++;
            }
        }
        return accepted;
    }
    private static void boundaries() {
        check(parseBatch(null, 1, 96, 7) == null);
        check(parseBatch(new byte[4], 0, 96, 7) == null);
        check(parseBatch(new byte[4], 65, 96, 7) == null);
        check(parseBatch(new byte[LIMIT + 1], 1, 96, 7) == null);
        check(parseBatch(new byte[]{0,0,0,1}, 1, 96, 7) == null);
        check(parseBatch(new byte[]{0,0,0,0,1}, 1, 96, 7) == null);
        check(parseBatch(new byte[]{-1,-1,-1,-1}, 1, 96, 7) == null);
        check(parseBatch(new byte[4], 2, 96, 7) == null);
        check(Arrays.equals(parseBatch(new byte[4], 1, 96, 7), new byte[RECORD]));
    }
    public static void main(String[] args) throws Exception {
        check(args.length == 2);
        System.load(Path.of(args[0]).toAbsolutePath().toString());
        boundaries();
        Path corpus = Path.of(args[1]);
        check(Files.size(corpus) <= 16L * LIMIT);
        int count = 0, accepted = 0, calls = 0, size = 0;
        List<Case> batch = new ArrayList<>();
        try (var reader = Files.newBufferedReader(corpus)) {
            for (String line; (line = reader.readLine()) != null;) {
                check(++count <= 3259 && line.length() <= 263000);
                String[] fields = line.split("\t", -1);
                check(fields.length == 4);
                Case row = new Case(Integer.parseInt(fields[0]), Long.parseLong(fields[1]), HexFormat.of().parseHex(fields[2]), fields[3]);
                check(row.raw.length <= 65536);
                if (!batch.isEmpty() && (batch.size() == 64 || size + 4 + row.raw.length > LIMIT || row.pt != batch.get(0).pt || row.ssrc != batch.get(0).ssrc)) {
                    accepted += verify(batch); calls++; batch.clear(); size = 0;
                }
                batch.add(row); size += 4 + row.raw.length;
            }
        }
        if (!batch.isEmpty()) { accepted += verify(batch); calls++; }
        check(count == 3259 && accepted == 2148 && calls < count);
        System.out.printf("JNI parity: %d cases, %d accepted, %d batch calls; all match%n", count, accepted, calls);
    }
}
