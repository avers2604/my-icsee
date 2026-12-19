package myicsee.app.camera

import myicsee.app.camera.OnvifMediaCodec.Direction
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** The worker owns a single authenticated connection through the final Stop. */
internal class XmPtzSession(
    connection: Connection,
    private val listener: Listener,
    idleMs: Int,
) : AutoCloseable {
    interface Listener {
        fun ready()

        fun stopped(acknowledged: Boolean)

        fun ended(failure: Exception?)
    }

    class Unconfirmed(
        cause: Exception,
    ) : IOException("PTZ command not confirmed", cause)

    fun interface Connection {
        @Throws(Exception::class)
        fun run(session: XmPtzSession)
    }

    private var connection: Connection? = connection
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private val idleNanos = TimeUnit.MILLISECONDS.toNanos(idleMs.toLong())
    private var ready = false
    private var closing = false
    private var active: XmPtzMove? = null
    private var expires = 0L
    private var idle = 0L

    constructor(
        client: DvripLightingClient,
        username: String,
        password: String,
        listener: Listener,
    ) : this(
        Connection { controller -> client.use { it.controlPtz(username, password, controller) } },
        listener,
        IDLE_MS,
    )

    fun start() {
        lock.withLock {
            val once = connection ?: return
            connection = null
            Thread({ run(once) }, "MyICSee-xm-ptz").start()
        }
    }

    // A Connection can throw any checked exception. Report it once at the worker boundary.
    @Suppress("TooGenericExceptionCaught")
    private fun run(once: Connection) {
        var failure: Exception? = null
        try {
            if (!closed()) once.run(this)
        } catch (unconfirmed: Unconfirmed) {
            failure = unconfirmed
        } catch (problem: Exception) {
            if (!closed()) failure = problem
        } finally {
            lock.withLock {
                closing = true
                ready = false
                active = null
            }
            listener.ended(failure)
        }
    }

    fun closed(): Boolean = lock.withLock { closing }

    fun press(direction: Direction?): Boolean =
        lock.withLock {
            if (direction == null || !available) return false
            active = XmPtzMove(direction)
            changed.signalAll()
            true
        }

    fun release() {
        lock.withLock { active?.cancel() }
    }

    fun stop() {
        lock.withLock {
            val current = active
            if (current != null) {
                current.cancel()
            } else if (available) {
                active = XmPtzMove(null)
                changed.signalAll()
            }
        }
    }

    override fun close() {
        lock.withLock {
            closing = true
            connection = null
            active?.cancel()
            changed.signalAll()
        }
    }

    private val available: Boolean
        get() = ready && !closing && active == null && remaining() > 0

    private fun remaining(): Long {
        val now = System.nanoTime()
        return minOf(expires - now, idle - now)
    }

    private fun awaitPress(): XmPtzMove? =
        lock.withLock {
            while (!closing && active == null) {
                val left = remaining()
                if (left <= 0) break
                changed.awaitNanos(left)
            }
            if (active == null) ready = false
            active
        }

    // Every failure after dispatch, including interruption, leaves motion unconfirmed.
    @Suppress("TooGenericExceptionCaught")
    @Throws(Exception::class)
    fun connected(link: XmPtzMove.Link) {
        lock.withLock {
            if (closing) return
            ready = true
            expires = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(MAX_SESSION_MS.toLong())
            idle = System.nanoTime() + idleNanos
        }
        listener.ready()
        var next = 1
        while (true) {
            val move = awaitPress() ?: break
            next =
                try {
                    move.execute(link, next)
                } catch (failure: Exception) {
                    if (move.sent()) throw Unconfirmed(failure)
                    throw failure
                }
            lock.withLock {
                active = null
                if (closing || next >= DvripLightingWire.MAX_PTZ_SEQUENCE) {
                    ready = false
                    return
                }
                idle = System.nanoTime() + idleNanos
            }
            listener.stopped(move.sent())
        }
    }

    companion object {
        const val MAX_SESSION_MS = 300_000
        private const val IDLE_MS = 15_000
    }
}
