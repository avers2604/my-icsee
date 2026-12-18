package myicsee.core

import java.util.concurrent.ThreadPoolExecutor

/** Synchronous worker-side bridge. The caller supplies an independently reviewed runtime and labels.
 * Plane storage must stay valid for this call. The runner must not retain or modify the RGB buffer,
 * and returned tensor arrays must remain immutable until process returns. No worker or camera is owned.
 * The monotonic clock must be nonthrowing and shared with frame capture (milliseconds).
 */
class LocalYuvInference(
    private val width: Int,
    private val height: Int,
    private val capacity: Int,
    labels: Map<Int, String>,
    private val clockMs: () -> Long,
    private val runModel: (ByteArray) -> Map<String, OnnxFloatTensor>?
) {
    private val adapter = LocalDetectionAdapter(width, height, capacity, labels)
    private val rgb = ByteArray(width * height * 3)
    private val session = LocalDetectionSession()

    fun start(epoch: Long, zones: DetectionZones = DetectionZones()) = session.start(epoch, zones)
    fun stop() = session.stop()
    fun current(): PersonObservation = session.current(clockMs())

    /** Null means skipped or retired; UNAVAILABLE means a failed admitted frame.
     * Delivery must still be fenced by the caller's camera epoch on the UI thread.
     */
    fun process(
        epoch: Long, capturedMs: Long, transform: InferenceFrameTransform,
        y: Yuv420Plane, u: Yuv420Plane, v: Yuv420Plane, color: YuvColor
    ): PersonObservation? {
        val ticket = session.tryAcquire(epoch, capturedMs, clockMs()) ?: return null
        var detections: List<LocalDetection>? = null
        var observation: PersonObservation?
        try {
            if (prepare(transform, y, u, v, color)) detections = evaluate(transform)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: Exception) {
            // A runtime/conversion failure is not evidence that no person is present.
        } finally {
            // Clear before releasing the slot: the next worker may reuse this same array.
            observation = finish(ticket, detections)
        }
        return observation
    }

    internal fun rejectFrame(epoch: Long, capturedMs: Long): LocalObservationEnvelope? =
        session.rejectFrame(epoch, capturedMs, clockMs())?.let {
            LocalObservationEnvelope(epoch, capturedMs, it)
        }

    /** Only LocalYuvWorker owns this executor; it uses AbortPolicy and never discards queued work. */
    internal fun submit(
        epoch: Long, capturedMs: Long, transform: InferenceFrameTransform,
        y: Yuv420Plane, u: Yuv420Plane, v: Yuv420Plane, color: YuvColor,
        executor: ThreadPoolExecutor, deliver: (LocalObservationEnvelope) -> Unit,
    ): Boolean {
        val ticket = session.tryAcquire(epoch, capturedMs, clockMs()) ?: return false
        var dispatched = false
        try {
            if (prepare(transform, y, u, v, color)) {
                // Capture metadata only. The task must never retain YUV planes.
                executor.execute { runPrepared(ticket, transform, deliver) }
                dispatched = true
            }
        } catch (_: RuntimeException) {
            // Conversion failure or executor rejection; retire the admitted frame below.
        } finally {
            if (!dispatched) publish(ticket, finish(ticket, null), deliver)
        }
        return dispatched
    }

    private fun runPrepared(
        ticket: LocalInferenceBudget.Ticket, transform: InferenceFrameTransform,
        deliver: (LocalObservationEnvelope) -> Unit,
    ) {
        var detections: List<LocalDetection>? = null
        try {
            detections = evaluate(transform)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: Exception) {
            // Failed inference is unavailable, not absence.
        } finally {
            publish(ticket, finish(ticket, detections), deliver)
        }
    }

    private fun prepare(
        transform: InferenceFrameTransform, y: Yuv420Plane, u: Yuv420Plane,
        v: Yuv420Plane, color: YuvColor,
    ): Boolean = transform.modelWidth == width && transform.modelHeight == height &&
        Yuv420Rgb.write(transform, y, u, v, color, rgb)

    private fun evaluate(transform: InferenceFrameTransform): List<LocalDetection>? {
        val output = runModel(rgb)?.let(OnnxOutputContract::read) ?: return null
        if (output.capacity != capacity) return null
        return adapter.decode(transform, output.count, output.boxes, output.classes, output.scores)
    }

    private fun finish(ticket: LocalInferenceBudget.Ticket, detections: List<LocalDetection>?): PersonObservation? {
        rgb.fill(0)
        return session.finish(ticket, clockMs(), detections)
    }

    private fun publish(ticket: LocalInferenceBudget.Ticket, result: PersonObservation?,
                        deliver: (LocalObservationEnvelope) -> Unit) {
        if (result != null) deliver(LocalObservationEnvelope(ticket.epoch, ticket.capturedMs, result))
    }
}
