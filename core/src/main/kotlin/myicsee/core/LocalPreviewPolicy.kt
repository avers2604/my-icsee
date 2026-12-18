package myicsee.core

private const val LEFT_EDGE = .35f
private const val RIGHT_EDGE = .65f

enum class PanHint { NONE, LEFT, RIGHT }

/** Display-space hints only. These are never camera commands or a physical light state. */
data class LocalPreviewPresentation(
    val state: PersonState,
    val box: NormalizedBox? = null,
    val pan: PanHint = PanHint.NONE,
    val light: Boolean = false,
)

/** Single UI owner. No image, worker, camera, command queue or persisted opt-in.
 * Start a new epoch on every lens/view change and use the same monotonic clock as capture.
 * A geometry change hides old results until the next accepted frame.
 */
class LocalPreviewPolicy {
    private val delivery = LocalObservationDelivery()
    private var transform: DetectionOverlayTransform? = null
    private var geometryFresh = false
    private var tracking = false
    private var lighting = false
    private var running = false

    fun start(epoch: Long) {
        delivery.start(epoch)
        running = true
        geometry(null)
        manualOverride()
    }

    fun stop() {
        delivery.stop()
        running = false
        geometry(null)
        manualOverride()
    }

    fun geometry(value: DetectionOverlayTransform?) {
        transform = value
        geometryFresh = false
    }

    /** Explicit foreground opt-in; callers must separately verify actuator capabilities. */
    fun configure(
        track: Boolean,
        illuminate: Boolean,
    ) {
        tracking = running && track
        lighting = running && illuminate
    }

    /** Latching manual priority: only a new explicit opt-in can restore hints. */
    fun manualOverride() {
        tracking = false
        lighting = false
    }

    fun accept(
        epoch: Long,
        capturedMs: Long,
        nowMs: Long,
        observation: PersonObservation,
    ): LocalPreviewPresentation? {
        val accepted = delivery.accept(epoch, capturedMs, nowMs, observation) ?: return null
        geometryFresh = transform != null
        return present(accepted)
    }

    fun current(nowMs: Long): LocalPreviewPresentation = present(delivery.current(nowMs))

    private fun present(observation: PersonObservation): LocalPreviewPresentation {
        val mapping = transform ?: return unavailable()
        if (!geometryFresh || !running) return unavailable()
        if (observation.state != PersonState.PRESENT) return LocalPreviewPresentation(observation.state)
        val box = observation.box?.let(mapping::toView) ?: return unavailable()
        val video = mapping.toView(NormalizedBox(0f, 0f, 1f, 1f)) ?: return unavailable()
        val x = ((box.left + box.right) / 2f - video.left) / (video.right - video.left)
        val pan =
            when {
                !tracking -> PanHint.NONE
                x < LEFT_EDGE -> PanHint.LEFT
                x > RIGHT_EDGE -> PanHint.RIGHT
                else -> PanHint.NONE
            }
        return LocalPreviewPresentation(PersonState.PRESENT, box, pan, lighting)
    }

    private fun unavailable() = LocalPreviewPresentation(PersonState.UNAVAILABLE)
}
