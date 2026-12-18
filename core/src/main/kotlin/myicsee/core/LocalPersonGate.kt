package myicsee.core

private const val CONFIRM_WINDOW_MS = 1000
private const val MAX_DETECTIONS = 64
private const val MAX_FRAME_AGE_MS = 500
private const val MIN_CONFIDENCE = 0.75f
private const val MIN_OVERLAP = 0.3f
private const val REQUIRED_MATCHES = 3

enum class DetectionKind { PERSON, OTHER }

data class NormalizedBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    internal fun valid() =
        listOf(left, top, right, bottom).all { it.isFinite() && it in 0f..1f } && right > left && bottom > top

    internal fun overlaps(other: NormalizedBox): Boolean {
        val intersection =
            (minOf(right, other.right) - maxOf(left, other.left)).coerceAtLeast(0f) *
                (minOf(bottom, other.bottom) - maxOf(top, other.top)).coerceAtLeast(0f)
        val union =
            (right - left) * (bottom - top) + (other.right - other.left) * (other.bottom - other.top) - intersection
        return union > 0f && intersection / union >= MIN_OVERLAP
    }
}

data class LocalDetection(
    val kind: DetectionKind,
    val confidence: Float,
    val box: NormalizedBox,
)

enum class PersonState { UNAVAILABLE, ABSENT, CONFIRMING, PRESENT, AMBIGUOUS }

data class PersonObservation(
    val state: PersonState,
    val box: NormalizedBox? = null,
)

/** Single-owner policy for an explicitly started, foreground, single-lens session.
 * No image storage, identity, network calls, or actuator commands. Times are monotonic milliseconds.
 */
class LocalPersonGate {
    private var epoch = 0L
    private var running = false
    private var lastFrame = -1L
    private var lastNow = -1L
    private var firstMatch = -1L
    private var count = 0
    private var previous: NormalizedBox? = null
    private var result = PersonObservation(PersonState.UNAVAILABLE)

    fun start(newEpoch: Long) {
        require(newEpoch > epoch)
        epoch = newEpoch
        running = true
        lastFrame = -1
        lastNow = -1
        clear()
    }

    fun stop() {
        running = false
        clear()
    }

    private fun clear(state: PersonState = PersonState.UNAVAILABLE): PersonObservation {
        count = 0
        previous = null
        firstMatch = -1
        result = PersonObservation(state)
        return result
    }

    internal fun invalidate(
        frameEpoch: Long,
        nowMs: Long,
    ): PersonObservation {
        if (!running || frameEpoch != epoch) return PersonObservation(PersonState.UNAVAILABLE)
        if (nowMs >= 0 && nowMs >= lastNow) lastNow = nowMs
        return clear()
    }

    fun current(nowMs: Long): PersonObservation {
        if (!running || nowMs < 0 || nowMs < lastNow) return clear()
        lastNow = nowMs
        if (lastFrame < 0 || nowMs - lastFrame > MAX_FRAME_AGE_MS) return clear()
        return result
    }

    private fun validFrame(
        capturedMs: Long,
        nowMs: Long,
    ) = capturedMs in 0..nowMs &&
        capturedMs > lastFrame &&
        nowMs - capturedMs <= MAX_FRAME_AGE_MS

    fun observe(
        frameEpoch: Long,
        capturedMs: Long,
        nowMs: Long,
        detections: List<LocalDetection>,
    ): PersonObservation {
        if (!running || frameEpoch != epoch) return PersonObservation(PersonState.UNAVAILABLE)
        if (nowMs < 0 || nowMs < lastNow) return clear()
        lastNow = nowMs
        return if (validFrame(capturedMs, nowMs)) classify(capturedMs, detections) else clear()
    }

    private fun classify(
        capturedMs: Long,
        detections: List<LocalDetection>,
    ): PersonObservation {
        if (lastFrame >= 0 && capturedMs - lastFrame > MAX_FRAME_AGE_MS) clear()
        lastFrame = capturedMs
        if (detections.size > MAX_DETECTIONS || detections.any { !it.valid() }) return clear()
        val people = detections.filter { it.kind == DetectionKind.PERSON && it.confidence >= MIN_CONFIDENCE }
        return when (people.size) {
            0 -> clear(PersonState.ABSENT)
            1 -> confirm(capturedMs, people.single().box)
            else -> clear(PersonState.AMBIGUOUS)
        }
    }

    private fun confirm(
        capturedMs: Long,
        box: NormalizedBox,
    ): PersonObservation {
        if (previous?.overlaps(box) != true ||
            (count < REQUIRED_MATCHES && capturedMs - firstMatch > CONFIRM_WINDOW_MS)
        ) {
            count = 0
            firstMatch = capturedMs
        }
        previous = box
        count = minOf(count + 1, REQUIRED_MATCHES)
        result =
            if (count == REQUIRED_MATCHES) {
                PersonObservation(
                    PersonState.PRESENT,
                    box,
                )
            } else {
                PersonObservation(PersonState.CONFIRMING)
            }
        return result
    }
}

internal fun LocalDetection.valid() = confidence in 0f..1f && box.valid()
