package myicsee.app.camera

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import myicsee.core.CameraSessionGate
import java.io.IOException

/** Cancellation closes the current client, but only worker completion releases the lease. */
internal class CameraSessionRunner(
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val gate = CameraSessionGate()

    fun resume() = gate.resume()

    fun pause() = gate.pause()

    suspend fun <T> execute(block: (CameraSessionGate.Lease) -> T): T {
        currentCoroutineContext().ensureActive()
        val lease = gate.begin() ?: throw IOException("Camera operation unavailable")
        try {
            return coroutineScope {
                // The cancellation callback is registered before dispatching blocking work.
                val watcher =
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        suspendCancellableCoroutine<Unit> { continuation ->
                            continuation.invokeOnCancellation { gate.cancel(lease) }
                        }
                    }
                try {
                    val result =
                        withContext(dispatcher) {
                            gate.requireCurrent(lease)
                            block(lease)
                        }
                    gate.requireCurrent(lease)
                    result
                } finally {
                    watcher.cancel()
                }
            }
        } finally {
            gate.finish(lease)
        }
    }

    fun <T : AutoCloseable, R> useClient(
        lease: CameraSessionGate.Lease,
        client: T,
        block: (T) -> R,
    ): R {
        if (!gate.attach(lease, client)) {
            runCatching { client.close() }
            throw java.util.concurrent.CancellationException("Camera session ended")
        }
        try {
            gate.requireCurrent(lease)
            return block(client)
        } finally {
            gate.closeClient(lease)
        }
    }

    fun <T> commit(
        lease: CameraSessionGate.Lease,
        block: () -> T,
    ): T = gate.commit(lease, block)
}
