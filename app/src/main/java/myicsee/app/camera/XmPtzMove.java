package myicsee.app.camera;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import myicsee.app.camera.OnvifMediaCodec.Direction;

/**
 * One explicit channel-0 action. Send the paired stop on the very same authenticated socket,
 * before waiting for a motion acknowledgement. A cancelled panel cannot start a new movement.
 */
final class XmPtzMove {
    interface Link {
        void send(int sequence, Direction direction) throws Exception;
        void acknowledge(int sequence) throws Exception;
    }

    private boolean cancelled;
    private volatile boolean sent;
    private final Direction direction; // null is an explicit stop
    XmPtzMove(Direction direction) { this.direction = direction; }

    synchronized void cancel() { cancelled = true; notifyAll(); }
    synchronized boolean cancelled() { return cancelled; }
    boolean sent() { return sent; }

    void execute(Link link) throws Exception {
        synchronized (this) {
            if (cancelled || sent) throw new IOException("PTZ operation retired");
            sent = true;
        }
        if (direction == null) {
            link.send(1, null);
            link.acknowledge(1);
            return;
        }
        try {
            link.send(1, direction);
            synchronized (this) {
                long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(220);
                while (!cancelled) {
                    long remaining = end - System.nanoTime();
                    if (remaining <= 0) break;
                    TimeUnit.NANOSECONDS.timedWait(this, remaining);
                }
            }
        } finally {
            link.send(2, null);
        }
        link.acknowledge(1);
        link.acknowledge(2);
    }
}
