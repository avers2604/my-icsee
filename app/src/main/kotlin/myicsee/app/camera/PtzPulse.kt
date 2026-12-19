package myicsee.app.camera

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** The independent Stop deadline starts at dispatch, even if the move has no reply. */
internal class PtzPulse
    @JvmOverloads
    constructor(
        private val stop: Stop,
        limitMillis: Int = TAP_MS,
    ) {
        fun interface Stop {
            @Throws(Exception::class)
            fun send()
        }

        private val release = CountDownLatch(1)
        private val durationNanos = TimeUnit.MILLISECONDS.toNanos(limitMillis.toLong())
        private var startedNanos = 0L
        private var started = false

        @Volatile private var denied = false

        init {
            require(limitMillis in 1..TimeUnit.SECONDS.toMillis(HOLD_SECONDS.toLong())) { "Invalid motion duration" }
        }

        private val task =
            FutureTask {
                val remaining = durationNanos - (System.nanoTime() - startedNanos)
                var interrupted = false
                try {
                    release.await(remaining, TimeUnit.NANOSECONDS)
                } catch (_: InterruptedException) {
                    interrupted = true
                }
                // Restore interruption only after giving the independent Stop a chance to write.
                try {
                    if (!denied) stop.send()
                } finally {
                    if (interrupted) Thread.currentThread().interrupt()
                }
            }

        @Synchronized
        fun sent() {
            check(!started) { "Already sent" }
            started = true
            startedNanos = System.nanoTime()
            Thread(task, "MyICSee-ptz-stop").start()
        }

        fun cancelWait() = release.countDown()

        fun denied() {
            denied = true
            release.countDown()
        }

        @Throws(Exception::class)
        fun await() {
            synchronized(this) { if (!started) return }
            try {
                task.get()
            } catch (failed: ExecutionException) {
                throw (failed.cause as? Exception ?: IOException("No stop acknowledgement", failed))
            }
        }

        companion object {
            const val HOLD_SECONDS = 3
            const val TAP_MS = 240
        }
    }
