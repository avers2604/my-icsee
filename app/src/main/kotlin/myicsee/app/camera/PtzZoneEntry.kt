package myicsee.app.camera

import myicsee.app.camera.OnvifMediaCodec.Preset
import myicsee.core.NormalizedBox
import myicsee.core.PersonObservation
import myicsee.core.PersonState

internal data class PtzZoneRequest(val motorLens: Int, val automatic: Boolean)

internal class PtzZonePosition(val link: PtzZoneLink, val preset: Preset)

/** A single foreground arm. Require an empty scene, then a confirmed person in one linked zone. */
internal class PtzZoneEntry(
    private val armedAt: Long,
    private val positions: List<PtzZonePosition>,
) {
    private var empty = 0
    private var clearSeen = false
    private var previous: PtzZonePosition? = null
    private var last = -1L
    private var offered: PtzZonePosition? = null
    private var spent = false

    @Volatile private var closed = false

    fun close() {
        closed = true
    }

    fun expired(now: Long) = closed || now - armedAt !in 0L until ARM_MS

    fun fresh(captured: Long, now: Long) =
        !expired(now) && captured >= armedAt && now - captured in 0L..FRESH_MS

    private fun reset() {
        clearSeen = false
        empty = 0
        previous = null
    }

    fun observe(observation: PersonObservation, captured: Long, now: Long): PtzZonePosition? {
        offered = null
        if (spent || !fresh(captured, now) || captured <= last) {
            reset()
            return null
        }
        if (last >= 0 && captured - last > FRESH_MS) reset()
        last = captured
        if (observation.state == PersonState.ABSENT) {
            previous = null
            empty++
            if (empty >= 2) clearSeen = true
            return null
        }
        empty = 0
        if (observation.state == PersonState.CONFIRMING) {
            previous = null
            return null
        }
        val box = observation.box
        if (!clearSeen || observation.state != PersonState.PRESENT || box == null) {
            reset()
            return null
        }
        val match = positions.singleOrNull { it.link.box.containsCenter(box) }
        if (match == null || (previous != null && previous !== match)) {
            reset()
            return null
        }
        val stable = previous === match
        previous = match
        offered = match.takeIf { stable }
        return offered
    }

    fun take(position: PtzZonePosition, captured: Long, now: Long): Boolean {
        if (spent || offered !== position || last != captured || !fresh(captured, now)) return false
        spent = true
        return true
    }

    private fun NormalizedBox.containsCenter(other: NormalizedBox): Boolean {
        val x = (other.left + other.right) / 2f
        val y = (other.top + other.bottom) / 2f
        return x in left..right && y in top..bottom
    }

    companion object {
        const val ARM_MS = 60_000L
        const val FRESH_MS = 500L

        fun allowAutomatic(single: Boolean, tracking: Int?): Boolean = single && tracking == 0
    }
}
