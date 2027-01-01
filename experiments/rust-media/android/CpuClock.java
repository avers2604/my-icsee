final class CpuClock {
    static long read() { return android.os.Debug.threadCpuTimeNanos(); }
    static void prepare() {
        if (read() < 0) throw new IllegalStateException("No ART thread CPU timer");
    }
}
