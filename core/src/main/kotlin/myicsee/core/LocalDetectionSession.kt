package myicsee.core

/** Serializes admission and observations across foreground lens sessions. Does not own a worker. */
class LocalDetectionSession {
    private val budget = LocalInferenceBudget()
    private val gate = LocalPersonGate()
    private var epoch = 0L
    private var running = false
    private var zones = DetectionZones()
    private var active: LocalInferenceBudget.Ticket? = null
    private var lastRejected = -1L

    @Synchronized
    fun start(
        newEpoch: Long,
        zones: DetectionZones = DetectionZones(),
    ) {
        require(newEpoch > epoch)
        budget.start(newEpoch)
        gate.start(newEpoch)
        epoch = newEpoch
        this.zones = zones
        lastRejected = -1L
        running = true
    }

    @Synchronized
    fun stop() {
        running = false
        budget.stop()
        gate.stop()
    }

    @Synchronized
    fun tryAcquire(
        frameEpoch: Long,
        capturedMs: Long,
        nowMs: Long,
    ): LocalInferenceBudget.Ticket? {
        val ticket = budget.tryAcquire(frameEpoch, capturedMs, nowMs) ?: return null
        active = ticket
        return ticket
    }

    /** Known fresh frame with unsupported decoder metadata. Invalidates older work, not its lease. */
    @Synchronized
    fun rejectFrame(
        frameEpoch: Long,
        capturedMs: Long,
        nowMs: Long,
    ): PersonObservation? {
        if (!running || frameEpoch != epoch || !budget.rejectFrame(frameEpoch, capturedMs, nowMs)) return null
        lastRejected = capturedMs
        return gate.invalidate(frameEpoch, nowMs)
    }

    /** Call only after the actual worker exits. Null detections mean failed inference, not absence.
     * Null return means retired or duplicate completion; caller must not publish that result.
     */
    @Synchronized
    fun finish(
        ticket: LocalInferenceBudget.Ticket,
        nowMs: Long,
        detections: List<LocalDetection>?,
    ): PersonObservation? {
        if (active !== ticket) return null
        active = null
        val allowed = budget.finish(ticket, nowMs)
        if (!running || ticket.epoch != epoch || ticket.capturedMs <= lastRejected) return null
        val filtered = if (allowed && detections != null) zones.filter(detections) else null
        return if (filtered ==
            null
        ) {
            gate.invalidate(ticket.epoch, nowMs)
        } else {
            gate.observe(ticket.epoch, ticket.capturedMs, nowMs, filtered)
        }
    }

    @Synchronized
    fun current(nowMs: Long): PersonObservation = gate.current(nowMs)
}
