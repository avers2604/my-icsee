package myicsee.core

/** Owns one decoder receipt ledger and inference worker across view/lens epochs.
 * Receipt time is local monotonic time, not remote capture time. The sink must
 * independently fence delivery by epoch and freshness. No camera or codec is owned.
 */
class LocalAnalysisSession(
    spec: DetectorSpec,
    private val clockMs: () -> Long,
    runModel: (ByteArray) -> Map<String, OnnxFloatTensor>?,
    deliver: (LocalObservationEnvelope) -> Unit,
) : AutoCloseable {
    private val ledger = DecoderFrameLedger()
    private val worker = LocalYuvWorker(spec, clockMs, runModel, deliver)
    private var epoch = 0L
    private var closed = false

    @Synchronized
    fun start(
        newEpoch: Long,
        zones: DetectionZones = DetectionZones(),
    ) {
        check(!closed)
        require(newEpoch > epoch)
        worker.start(newEpoch, zones)
        ledger.start(newEpoch)
        epoch = newEpoch
    }

    @Synchronized
    fun stop() {
        ledger.stop()
        worker.stop()
    }

    /** Record a unique input tag immediately before codec submission. */
    @Synchronized
    fun input(
        frameEpoch: Long,
        ptsUs: Long,
        receivedMs: Long,
    ): Boolean = !closed && ledger.record(frameEpoch, ptsUs, receivedMs, clockMs())

    /** Consume metadata exactly once, even if inference is busy. The callback is synchronous
     * and must not retain the worker or any image. No lock is held during pixel conversion.
     * If retired concurrently, the worker's own epoch fence rejects the old frame.
     */
    fun output(
        frameEpoch: Long,
        ptsUs: Long,
        submit: (LocalYuvWorker, Long) -> Boolean,
    ): Boolean {
        val receipt =
            synchronized(this) {
                if (closed) null else ledger.consume(frameEpoch, ptsUs, clockMs())
            } ?: return false
        return submit(worker, receipt)
    }

    @Synchronized
    override fun close() {
        closed = true
        ledger.stop()
        worker.close()
    }

    /** Off UI and worker threads only. A timeout does not authorize runtime disposal. */
    fun awaitTermination(timeoutMs: Long): Boolean = worker.awaitTermination(timeoutMs)
}
