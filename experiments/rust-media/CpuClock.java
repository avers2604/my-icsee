import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;

final class CpuClock {
    private static final ThreadMXBean clock = ManagementFactory.getThreadMXBean();
    static void prepare() {
        if (!clock.isCurrentThreadCpuTimeSupported()) throw new IllegalStateException("No thread CPU timer");
        if (!clock.isThreadCpuTimeEnabled()) clock.setThreadCpuTimeEnabled(true);
    }
    static long read() { return clock.getCurrentThreadCpuTime(); }
}
