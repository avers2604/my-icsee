package myicsee.app.camera;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** One manually requested pan/tilt. The Stop has its own connection and deadline,
 * independent of the motion reply and of the lifetime of the panel. */
final class PtzPulse {
    interface Stop { void send() throws Exception; }
    private final FutureTask<Void> task;
    static final int HOLD_SECONDS = 3;
    private final long durationNanos;
    private long startedNanos;
    private boolean stopNow, denied, started;

    PtzPulse(Stop stop) { this(stop, 240); }

    PtzPulse(Stop stop, int limitMillis) {
        if (limitMillis <= 0 || limitMillis > HOLD_SECONDS * 1000)
            throw new IllegalArgumentException("Invalid motion duration");
        durationNanos = TimeUnit.MILLISECONDS.toNanos(limitMillis);
        task = new FutureTask<>(() -> {
            synchronized (this) {
                while (!stopNow && !denied) {
                    long remaining = durationNanos - (System.nanoTime() - startedNanos);
                    if (remaining <= 0) break;
                    TimeUnit.NANOSECONDS.timedWait(this, remaining);
                }
                if (denied) return null;
            }
            stop.send();
            return null;
        });
    }

    synchronized void sent() {
        if (started) throw new IllegalStateException("Already sent");
        started = true;
        startedNanos = System.nanoTime();
        new Thread(task, "MyICSee-ptz-stop").start();
    }

    synchronized void cancelWait() { stopNow = true; notifyAll(); }
    synchronized void denied() { denied = true; notifyAll(); }

    void await() throws Exception {
        synchronized (this) { if (!started) return; }
        try {
            task.get();
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof Exception error) throw error;
            throw new java.io.IOException("No stop acknowledgement");
        }
    }
}
