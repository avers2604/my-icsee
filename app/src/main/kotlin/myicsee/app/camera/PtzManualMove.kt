package myicsee.app.camera

import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

/**
 * One user-initiated step or preset recall. A cancellation before the write suppresses the move.
 * During a write, defer Stop until the bytes leave the socket. Never wait for the move reply first.
 */
internal class PtzManualMove(
    private val valid: () -> Boolean = { true },
    stop: () -> Unit,
) {
    private val job = FutureTask { stop() }
    private var cancelled = false
    private var written = false
    private var stopping = false
    private var retired = false

    @Synchronized
    fun checkDispatch() {
        if (cancelled || written || retired || !valid()) throw IOException("Cancelled movement")
    }

    @Synchronized
    fun sent() {
        written = true
        stopIfNeeded()
    }

    @Synchronized
    fun cancel() {
        cancelled = true
        stopIfNeeded()
    }

    private fun stopIfNeeded() {
        if (cancelled && written && !stopping && !retired) {
            stopping = true
            Thread(job, "MyICSee-ptz-cancel").start()
        }
    }

    fun finish(): Boolean {
        synchronized(this) {
            retired = true
            if (!stopping) return false
        }
        try {
            job.get()
        } catch (failure: ExecutionException) {
            throw IOException("Stop unconfirmed", failure)
        }
        return true
    }
}
