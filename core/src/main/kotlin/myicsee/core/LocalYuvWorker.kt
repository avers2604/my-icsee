package myicsee.core

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Owns one inference worker, never a codec Image or camera. Submit copies into model RGB
 * synchronously while the decoder owns the planes; JNI inference runs on the worker.
 * The result sink must be nonthrowing, thread-safe and epoch-fenced (e.g. mailbox).
 * After close, the runtime owner must await termination off the UI thread before freeing JNI.
 */
class LocalYuvWorker(
    width: Int,
    height: Int,
    capacity: Int,
    labels: Map<Int, String>,
    clockMs: () -> Long,
    runModel: (ByteArray) -> Map<String, OnnxFloatTensor>?,
    private val deliver: (LocalObservationEnvelope) -> Unit,
) : AutoCloseable {
    private val inference = LocalYuvInference(width, height, capacity, labels, clockMs, runModel)
    private val executor = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(1),
        { runnable -> Thread(runnable, "myicsee-local-inference") },
        ThreadPoolExecutor.AbortPolicy(),
    )

    @Synchronized
    fun start(epoch: Long, zones: DetectionZones = DetectionZones()) {
        check(!executor.isShutdown)
        inference.start(epoch, zones)
    }

    @Synchronized
    fun stop() = inference.stop()

    /** False means not dispatched. An admitted malformed frame can still deliver UNAVAILABLE.
     * Plane storage is borrowed only until this method returns. No frame queue is retained.
     */
    fun submit(
        epoch: Long, capturedMs: Long, transform: InferenceFrameTransform,
        y: Yuv420Plane, u: Yuv420Plane, v: Yuv420Plane, color: YuvColor,
    ): Boolean = inference.submit(epoch, capturedMs, transform, y, u, v, color, executor, deliver)

    /** Unsupported image/format at a known receipt time. Ordinary busy drops do not use this. */
    fun rejectFrame(epoch: Long, capturedMs: Long): Boolean {
        val result = inference.rejectFrame(epoch, capturedMs) ?: return false
        deliver(result)
        return true
    }

    /** Nonblocking retirement. Never interrupts or pretends to finish an in-flight native call. */
    @Synchronized
    override fun close() {
        inference.stop()
        executor.shutdown()
    }

    /** Only call off UI and worker threads. False means runtime resources must remain alive. */
    fun awaitTermination(timeoutMs: Long): Boolean {
        require(timeoutMs >= 0)
        return executor.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS)
    }
}
