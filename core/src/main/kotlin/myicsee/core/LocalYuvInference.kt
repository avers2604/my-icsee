package myicsee.core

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
            if (transform.modelWidth == width && transform.modelHeight == height &&
                Yuv420Rgb.write(transform, y, u, v, color, rgb)) {
                val output = runModel(rgb)?.let(OnnxOutputContract::read)
                if (output != null && output.capacity == capacity) {
                    detections = adapter.decode(transform, output.count, output.boxes, output.classes, output.scores)
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: Exception) {
            // A runtime/conversion failure is not evidence that no person is present.
        } finally {
            // Clear before releasing the slot: the next worker may reuse this same array.
            rgb.fill(0)
            observation = session.finish(ticket, clockMs(), detections)
        }
        return observation
    }
}
