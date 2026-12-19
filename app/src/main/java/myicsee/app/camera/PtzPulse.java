package myicsee.app.camera;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** One short, manually requested pan/tilt. The Stop has its own connection and deadline,
 * independent of the motion reply and of the lifetime of the panel. */
final class PtzPulse {
    interface Stop { void send() throws Exception; }
    private final FutureTask<Void> task;
    private boolean stopNow, denied, started;

    PtzPulse(Stop stop) {
        task = new FutureTask<>(() -> {
            synchronized (this) {
                long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(240);
                while (!stopNow && !denied) {
                    long remaining = end - System.nanoTime();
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
