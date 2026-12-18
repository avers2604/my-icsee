package myicsee.core

import java.io.IOException
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

private const val MAX_PACKET = 4096
private const val MAX_POLLS = 3

/** Owns the read side of one talk socket. Start/close belong to the talk worker, not UI. */
class TalkDrain(
    private val socket: Socket,
    private val onFailure: Runnable,
) : AutoCloseable {
    @Volatile private var stopping = false
    private val worker = Thread(::drain, "MyICSee-talk-drain").apply { isDaemon = true }

    fun start() {
        check(!stopping)
        worker.start()
    }

    private fun drain() {
        val discard = ByteArray(MAX_PACKET)
        try {
            val input = socket.getInputStream()
            consume(input, discard)
        } catch (_: IOException) {
            // EOF or read failure is terminal for this talk session.
        } finally {
            discard.fill(0)
            if (!stopping) onFailure.run()
        }
    }

    private fun consume(
        input: java.io.InputStream,
        discard: ByteArray,
    ) {
        while (!stopping) {
            try {
                if (input.read(discard) <= 0) break
            } catch (_: SocketTimeoutException) {
                // The owner enforces the session deadline and closes the socket on cancel.
            }
        }
    }

    @Throws(IOException::class)
    override fun close() {
        check(Thread.currentThread() !== worker) { "Talk drain cannot join itself" }
        stopping = true
        try {
            socket.close()
        } finally {
            awaitStop()
        }
    }

    private fun awaitStop() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(MAX_POLLS.toLong())
        var interrupted = false
        try {
            while (worker.isAlive) {
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0) throw IOException("Talk drain did not stop")
                try {
                    worker.join(maxOf(1L, TimeUnit.NANOSECONDS.toMillis(remaining)))
                } catch (_: InterruptedException) {
                    interrupted = true
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }
}
