package myicsee.core

/** Serializes admission and observations across foreground lens sessions. Does not own a worker. */
class LocalDetectionSession {
    private val budget = LocalInferenceBudget()
    private val gate = LocalPersonGate()
    private var epoch = 0L
    private var running = false
    private var zones = DetectionZones()
    private var active: LocalInferenceBudget.Ticket? = null

    @Synchronized
    fun start(newEpoch: Long, zones: DetectionZones = DetectionZones()) {
        require(newEpoch > epoch)
        budget.start(newEpoch)
        gate.start(newEpoch)
        epoch = newEpoch
        this.zones = zones
        running = true
    }

    @Synchronized
    fun stop() {
        running = false
        budget.stop()
        gate.stop()
    }

    @Synchronized
    fun tryAcquire(frameEpoch: Long, capturedMs: Long, nowMs: Long): LocalInferenceBudget.Ticket? {
        val ticket = budget.tryAcquire(frameEpoch, capturedMs, nowMs) ?: return null
        active = ticket
        return ticket
    }

    /** Call only after the actual worker exits. Null detections mean failed inference, not absence.
     * Null return means retired or duplicate completion; caller must not publish that result.
     */
    @Synchronized
    fun finish(ticket: LocalInferenceBudget.Ticket, nowMs: Long, detections: List<LocalDetection>?): PersonObservation? {
        if (active !== ticket) return null
        active = null
        val allowed = budget.finish(ticket, nowMs)
        if (!running || ticket.epoch != epoch) return null
        if (!allowed || detections == null) return gate.invalidate(ticket.epoch, nowMs)
        val filtered = zones.filter(detections) ?: return gate.invalidate(ticket.epoch, nowMs)
        return gate.observe(ticket.epoch, ticket.capturedMs, nowMs, filtered)
    }

    @Synchronized
    fun current(nowMs: Long): PersonObservation = gate.current(nowMs)
}
