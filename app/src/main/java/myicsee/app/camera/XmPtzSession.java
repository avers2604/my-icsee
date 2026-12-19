package myicsee.app.camera;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import myicsee.app.camera.OnvifMediaCodec.Direction;

/** One authenticated DVRIP connection, exclusively owned by the worker until Stop completes. */
final class XmPtzSession implements AutoCloseable {
    static final int MAX_SESSION_MS = 300_000;
    private static final int IDLE_MS = 15_000;

    interface Listener {
        void ready();
        void stopped(boolean acknowledged);
        void ended(Exception failure);
    }
    static final class Unconfirmed extends IOException {
        Unconfirmed(Exception cause) { super("PTZ command not confirmed", cause); }
    }

    interface Connection {
        void run(XmPtzSession session) throws Exception;
    }

    private Connection connection;
    private final Listener listener;
    private final long idleNanos;
    private boolean ready, closing;
    private XmPtzMove active;
    private long expires, idle;

    XmPtzSession(DvripLightingClient client, String username, String password, Listener listener) {
        this(controller -> {
            try (client) { client.controlPtz(username, password, controller); }
        }, listener, IDLE_MS);
    }

    XmPtzSession(Connection connection, Listener listener, int idleMs) {
        this.connection = connection;
        this.listener = listener;
        idleNanos = TimeUnit.MILLISECONDS.toNanos(idleMs);
    }

    synchronized void start() {
        if (connection == null || closing) return;
        Connection once = connection;
        connection = null;
        new Thread(() -> run(once), "MyICSee-xm-ptz").start();
    }

    private void run(Connection once) {
        Exception failure = null;
        try {
            if (!closed()) once.run(this);
        } catch (Exception problem) {
            if (!closed() || problem instanceof Unconfirmed) failure = problem;
        } finally {
            synchronized (this) { closing = true; ready = false; active = null; }
            listener.ended(failure);
        }
    }

    synchronized boolean closed() { return closing; }

    synchronized boolean press(Direction direction) {
        if (direction == null || !available()) return false;
        active = new XmPtzMove(direction);
        notifyAll();
        return true;
    }

    synchronized void release() {
        if (active != null) active.cancel();
    }

    synchronized void stop() {
        if (active != null) active.cancel();
        else if (available()) {
            active = new XmPtzMove(null);
            notifyAll();
        }
    }

    @Override public synchronized void close() {
        closing = true;
        connection = null;
        release();
        notifyAll();
    }

    private boolean available() {
        return ready && !closing && active == null && remaining() > 0;
    }

    private long remaining() {
        long now = System.nanoTime();
        return Math.min(expires - now, idle - now);
    }

    private synchronized XmPtzMove awaitPress() throws InterruptedException {
        while (!closing && active == null) {
            long left = remaining();
            if (left <= 0) break;
            TimeUnit.NANOSECONDS.timedWait(this, left);
        }
        if (active == null) ready = false;
        return active;
    }

    void connected(XmPtzMove.Link link) throws Exception {
        synchronized (this) {
            if (closing) return;
            ready = true;
            expires = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(MAX_SESSION_MS);
            idle = System.nanoTime() + idleNanos;
        }
        listener.ready();
        int next = 1;
        while (true) {
            XmPtzMove move = awaitPress();
            if (move == null) return;
            try {
                next = move.execute(link, next);
            } catch (Exception e) {
                if (move.sent()) throw new Unconfirmed(e);
                throw e;
            }
            synchronized (this) {
                active = null;
                if (closing || next >= DvripLightingWire.MAX_PTZ_SEQUENCE) {
                    ready = false;
                    return;
                }
                idle = System.nanoTime() + idleNanos;
            }
            listener.stopped(move.sent());
        }
    }
}
