package myicsee.app.camera;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import myicsee.app.camera.OnvifMediaCodec.Direction;

/** A single hold. The original socket gets its Stop before either reply is read. */
final class XmPtzMove {
    static final int MAX_HOLD_MS = 3000;
    interface Link {
        default void checkNetwork() throws Exception {}
        void send(int sequence, Direction direction) throws Exception;
        default void stop(int sequence, Direction previous) throws Exception { send(sequence, null); }
        void acknowledge(int sequence) throws Exception;
    }

    private boolean cancelled;
    private volatile boolean sent;
    private final Direction direction; // null is an explicit Stop
    private final long deadline;

    XmPtzMove(Direction direction) {
        this.direction = direction;
        deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(MAX_HOLD_MS);
    }

    synchronized void cancel() { cancelled = true; notifyAll(); }
    boolean sent() { return sent; }

    void execute(Link link) throws Exception {
        if (execute(link, 1) == 1) throw new IOException("PTZ operation retired");
    }

    /** Return the next unused sequence number. A released, queued press sends nothing. */
    int execute(Link link, int sequence) throws Exception {
        if (direction != null) link.checkNetwork();
        synchronized (this) {
            if (sent) throw new IOException("PTZ operation retired");
            if (direction != null && (cancelled || deadline - System.nanoTime() <= 0)) return sequence;
            sent = true;
        }
        if (direction == null) {
            link.send(sequence, null);
            link.acknowledge(sequence);
            return sequence + 1;
        }
        try {
            link.send(sequence, direction);
            synchronized (this) {
                while (!cancelled) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) break;
                    TimeUnit.NANOSECONDS.timedWait(this, remaining);
                }
            }
        } finally {
            link.stop(sequence + 1, direction);
        }
        link.acknowledge(sequence);
        link.acknowledge(sequence + 1);
        return sequence + 2;
    }
}
