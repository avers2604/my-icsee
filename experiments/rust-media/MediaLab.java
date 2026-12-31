import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import myicsee.app.camera.EncodedReplayKt;
import myicsee.app.camera.ReplayUnit;
import myicsee.app.camera.ReplayWindow;
import myicsee.app.camera.VisionInput;
import myicsee.app.camera.VisionRgb;
import myicsee.core.G711Alaw;
import myicsee.core.G711ArchiveAudio;

/** Local synthetic data only. Call the unmodified Kotlin classes compiled for the app. */
public final class MediaLab {
    static { System.loadLibrary("media_lab"); }
    private static native void rgb(int[] argb, ByteBuffer out, int w, int h, boolean critical);
    private static native byte[] encode(short[] samples);
    private static native short[] decode(byte[] bytes);
    private static native boolean key(byte[] frame, boolean hevc, boolean critical);
    private static native int[] merge(long[] video, long[] audio);

    private static final ThreadMXBean clock = ManagementFactory.getThreadMXBean();
    private static final int ROUNDS = 9;
    private static volatile long sink;
    private static volatile Object output;

    private static void require(boolean valid, String label) {
        if (!valid) throw new AssertionError(label);
    }

    private static void rejects(Runnable block) {
        try {
            block.run();
            throw new AssertionError("Invalid input accepted");
        } catch (IllegalArgumentException expected) { }
    }

    private static ByteBuffer canvas() {
        ByteBuffer result = ByteBuffer.allocateDirect(320 * 320 * 3);
        while (result.hasRemaining()) result.put((byte) 127);
        return result.rewind();
    }

    private static void checkRgb(Random random) {
        int[][] shapes = {{320,180}, {180,320}, {319,179}, {1,1}, {320,320}, {83,111}};
        for (int[] shape : shapes) {
            int w = shape[0], h = shape[1];
            try (VisionRgb source = new VisionRgb(new VisionInput(w, h))) {
                ByteBuffer normal = canvas(), critical = canvas();
                int[] pixels = source.getPixels();
                for (int k = 0; k < 4; k++) {
                    Arrays.setAll(pixels, i -> random.nextInt());
                    int[] copy = pixels.clone();
                    source.pack();
                    rgb(pixels, normal, w, h, false);
                    rgb(pixels, critical, w, h, true);
                    require(Arrays.equals(copy, pixels), "input overwritten");
                    require(normal.equals(source.getTensor()) && critical.equals(source.getTensor()), "RGB");
                }
            }
        }
        rejects(() -> rgb(new int[1], canvas(), 0, 1, false));
        rejects(() -> rgb(new int[1], canvas(), 2, 1, false));
        rejects(() -> rgb(new int[1], ByteBuffer.allocateDirect(2), 1, 1, true));
    }

    private static void checkAudio() {
        short[] pcm = new short[320];
        byte[] codes = new byte[320];
        for (int i = 0; i < 65536; i += pcm.length) {
            for (int j = 0; j < pcm.length; j++) pcm[j] = (short)(i + j);
            require(Arrays.equals(G711Alaw.encodeBlock(pcm), encode(pcm)), "A-law encoder");
        }
        for (int i = 0; i < codes.length; i++) codes[i] = (byte)i;
        require(Arrays.equals(G711ArchiveAudio.decodeBlock(codes), decode(codes)), "A-law decoder");
        rejects(() -> encode(new short[319]));
        rejects(() -> decode(new byte[321]));
    }

    private static void checkKey(Random random) {
        for (int i = 0; i < 2048; i++) {
            byte[] data = new byte[i % 251];
            random.nextBytes(data);
            if (i % 3 != 0 && data.length >= 4) {
                int offset = random.nextInt(data.length - 3);
                data[offset] = data[offset + 1] = 0;
                data[offset + 2] = 1;
                data[offset + 3] = (byte)i;
            }
            for (boolean hevc : new boolean[]{true, false}) {
                boolean result = EncodedReplayKt.isRandomAccess(data, hevc);
                require(result == key(data, hevc, false) && result == key(data, hevc, true), "NAL");
            }
        }
    }

    /** Include collecting JVM timestamps and reconstructing the list of original objects. */
    private static final class Replay {
        final ReplayWindow window = new ReplayWindow();
        final ReplayUnit[] frames, sounds;
        Replay(int v, int a) {
            frames = new ReplayUnit[v];
            sounds = new ReplayUnit[a];
            for (int i = 0; i < v; i++)
                window.add(frames[i] = new ReplayUnit(new byte[]{1}, i * 40_000L, i % 25 == 0, false), 30);
            for (int i = 0; i < a; i++)
                window.add(sounds[i] = new ReplayUnit(new byte[]{2}, i * 20_000L, false, true), 30);
        }
        List<ReplayUnit> nativeList() {
            long[] video = new long[frames.length], audio = new long[sounds.length];
            for (int i = 0; i < frames.length; ++i) video[i] = frames[i].getUs();
            for (int i = 0; i < sounds.length; ++i) audio[i] = sounds[i].getUs();
            int[] order = merge(video, audio);
            List<ReplayUnit> list = new ArrayList<>(order.length);
            for (int index : order) list.add(index < 0 ? sounds[~index] : frames[index]);
            return list;
        }
        void verify() {
            List<ReplayUnit> expected = window.snapshot(true), actual = nativeList();
            require(expected.size() == actual.size(), "Replay length");
            for (int i = 0; i < expected.size(); i++)
                require(expected.get(i) == actual.get(i), "Replay order");
        }
    }

    private static void verify() {
        Random random = new Random(28);
        checkRgb(random);
        checkAudio();
        checkKey(random);
        for (int i = 0; i < 100; ++i) new Replay(i, random.nextInt(240)).verify();
        new Replay(750, 1500).verify();
        new Replay(750, 0).verify();
        rejects(() -> merge(new long[3000], new long[1100]));
        System.out.println("PASS: RGB, PCM16/A-law, AVC/HEVC, replay order, input guards");
    }

    @FunctionalInterface interface Operation { int run(int i); }
    private record Case(String label, Operation operation) {}

    private static long batch(int count, Operation operation) {
        long sum = 0;
        for (int i = 0; i < count; ++i) sum += operation.run(i);
        sink = sum;
        return sum;
    }

    private static void measure(String name, int count, Case... variants) {
        double[][] cpu = new double[variants.length][ROUNDS];
        double[][] wall = new double[variants.length][ROUNDS];
        long reference = batch(count, variants[0].operation);
        for (int round = -4; round < ROUNDS; round++) {
            for (int n = 0; n < variants.length; n++) {
                int which = Math.floorMod(round + n, variants.length);
                long t = System.nanoTime(), start = clock.getCurrentThreadCpuTime();
                long value = batch(count, variants[which].operation);
                long used = clock.getCurrentThreadCpuTime() - start, elapsed = System.nanoTime() - t;
                require(value == reference, "benchmark checksum " + name);
                if (round >= 0) {
                    cpu[which][round] = used / (double)count;
                    wall[which][round] = elapsed / (double)count;
                }
            }
        }
        for (int i = 0; i < variants.length; ++i) {
            Arrays.sort(cpu[i]);
            Arrays.sort(wall[i]);
            System.out.printf(Locale.ROOT, "%s,%s,%d,%.1f,%.1f,%.1f,%.1f%n",
                name, variants[i].label, count, cpu[i][ROUNDS/2], cpu[i][0], cpu[i][ROUNDS-1], wall[i][ROUNDS/2]);
        }
    }

    private static void benchmark() {
        require(clock.isCurrentThreadCpuTimeSupported(), "No CPU timer");
        if (!clock.isThreadCpuTimeEnabled()) clock.setThreadCpuTimeEnabled(true);
        Random random = new Random(28);
        System.out.println("case,implementation,iterations,cpu_median_ns,cpu_min_ns,cpu_max_ns,wall_median_ns");
        try (VisionRgb frame = new VisionRgb(new VisionInput(320,180))) {
            int[] pixels = frame.getPixels();
            Arrays.setAll(pixels, i -> random.nextInt());
            ByteBuffer out = canvas();
            measure("RGB_320x180", 256,
                new Case("Kotlin", i -> {
                    frame.pack();
                    return frame.getTensor().get(67200 + i);
                }),
                new Case("RustJNI", i -> {
                    rgb(pixels, out, 320, 180, false);
                    return out.get(67200 + i);
                }),
                new Case("RustCritical", i -> {
                    rgb(pixels, out, 320, 180, true);
                    return out.get(67200 + i);
                }));
        }
        short[][] samples = new short[16][320];
        byte[][] codes = new byte[16][320];
        for (short[] input : samples) {
            for (int i = 0; i < input.length; i++) input[i] = (short)random.nextInt();
        }
        for (byte[] input : codes) random.nextBytes(input);
        measure("A-law_ENC_320", 6000,
            new Case("Kotlin", i -> consume(G711Alaw.encodeBlock(samples[i & 15]))),
            new Case("RustJNI", i -> consume(encode(samples[i & 15]))));
        measure("A-law_DEC_320", 6000,
            new Case("Kotlin", i -> consume(G711ArchiveAudio.decodeBlock(codes[i & 15]))),
            new Case("RustJNI", i -> consume(decode(codes[i & 15]))));
        for (int offset : new int[]{16, 4096}) {
            byte[][] frames = new byte[16][32768];
            for (int n = 0; n < frames.length; n++) {
                byte[] f = frames[n];
                Arrays.fill(f, (byte)0x44);
                f[0] = f[1] = 0;
                f[2] = 1;
                f[3] = (byte)((n & 1) == 1 ? 64 : 7);
                f[offset] = f[offset+1] = 0;
                f[offset+2] = 1;
                f[offset+3] = (byte)((n & 1) == 1 ? ((n & 2) == 0 ? 38 : 2) : ((n & 2) == 0 ? 5 : 1));
            }
            measure("NAL_32KiB_at_" + offset, 2048,
                new Case("Kotlin", i -> EncodedReplayKt.isRandomAccess(frames[i&15], (i&1)==1) ? 1 : 0),
                new Case("RustJNI", i -> key(frames[i&15], (i&1)==1, false) ? 1 : 0),
                new Case("RustCritical", i -> key(frames[i&15], (i&1)==1, true) ? 1 : 0));
        }
        Replay clip = new Replay(750, 1500);
        measure("Merge_750_1500", 384,
            new Case("Kotlin", i -> consume(clip.window.snapshot(true))),
            new Case("RustJNI", i -> consume(clip.nativeList())));
    }

    private static int consume(byte[] block) { output = block; return block[123]; }
    private static int consume(short[] block) { output = block; return block[123]; }
    private static int consume(List<ReplayUnit> list) { output = list; return list.size(); }

    public static void main(String[] args) {
        verify();
        if (args.length == 0) benchmark();
        else require(Arrays.equals(args, new String[]{"--test"}), "unexpected argument");
    }
}
