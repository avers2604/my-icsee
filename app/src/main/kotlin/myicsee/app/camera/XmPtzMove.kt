package myicsee.app.camera

import myicsee.app.camera.OnvifMediaCodec.Direction
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** One bounded hold. Its Stop uses the original socket before either reply is read. */
internal class XmPtzMove(
    private val direction: Direction?,
) {
    interface Link {
        @Throws(Exception::class)
        fun checkNetwork() = Unit

        @Throws(Exception::class)
        fun send(
            sequence: Int,
            direction: Direction?,
        )

        @Throws(Exception::class)
        fun stop(
            sequence: Int,
            previous: Direction,
        ) = send(sequence, null)

        @Throws(Exception::class)
        fun acknowledge(sequence: Int)
    }

    private val released = CountDownLatch(1)
    private val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(MAX_HOLD_MS.toLong())

    @Volatile private var sent = false

    @Synchronized
    fun cancel() = released.countDown()

    fun sent() = sent

    @Throws(Exception::class)
    fun execute(link: Link) {
        if (execute(link, 1) == 1) throw IOException("PTZ operation retired")
    }

    /** Return the next unused sequence number. A released, queued press sends nothing. */
    @Throws(Exception::class)
    fun execute(
        link: Link,
        sequence: Int,
    ): Int {
        if (direction != null) link.checkNetwork()
        synchronized(this) {
            if (sent) throw IOException("PTZ operation retired")
            if (direction != null && (released.count == 0L || deadline - System.nanoTime() <= 0)) return sequence
            sent = true
        }
        return if (direction == null) {
            link.send(sequence, null)
            link.acknowledge(sequence)
            sequence + 1
        } else {
            try {
                link.send(sequence, direction)
                released.await(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
            } finally {
                link.stop(sequence + 1, direction)
            }
            link.acknowledge(sequence)
            link.acknowledge(sequence + 1)
            sequence + 2
        }
    }

    companion object {
        const val MAX_HOLD_MS = PtzPulse.HOLD_SECONDS * 1000
    }
}
