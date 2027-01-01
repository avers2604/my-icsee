package myicsee.app.camera

import myicsee.core.DetectionKind
import myicsee.core.LocalDetection
import myicsee.core.LocalPersonGate
import myicsee.core.NormalizedBox
import myicsee.core.PersonObservation
import myicsee.core.PersonState

/** Worker-owned, ephemeral geometry. No images or identities. A gap always requires another tap. */
internal class VisionChoice {
    data class Candidate(val captured: Long, val box: NormalizedBox)
    private val gate = LocalPersonGate().apply { start(1L) }
    private var previous: Candidate? = null
    private var last = -1L
    private var selected: Candidate? = null

    @Volatile var offers: List<Candidate> = emptyList()
        private set

    @Synchronized fun pick(candidate: Candidate, now: Long): Boolean {
        if (candidate !in offers || now - candidate.captured !in 0L..500L) return false
        selected = candidate
        offers = emptyList()
        return true
    }

    @Synchronized fun observe(
        people: List<LocalDetection>,
        allowed: List<LocalDetection>,
        captured: Long,
        now: Long,
    ): PersonObservation {
        val before = selected ?: previous
        selected = null
        previous = null
        offers = emptyList()
        if (captured <= last || now - captured !in 0L..500L) {
            gate.observe(1, captured, now, emptyList())
            return PersonObservation(PersonState.UNAVAILABLE)
        }
        last = captured
        val eligible = allowed.filter { person ->
            person.kind == DetectionKind.PERSON && person.confidence in .75f..1f &&
                people.count { overlap(person.box, it.box) > .08f } == 1
        }
        if (before != null && captured - before.captured in 1L..500L) {
            val match = people.singleOrNull { overlap(before.box, it.box) > .08f }
            if (match != null && match in eligible && overlap(before.box, match.box) >= .42f) {
                previous = Candidate(captured, match.box)
                return gate.observe(1, captured, now, listOf(match))
            }
        }
        gate.observe(1, captured, now, emptyList())
        offers = eligible.sortedBy { it.box.left }.take(10).map { Candidate(captured, it.box) }
        return PersonObservation(if (people.isEmpty()) PersonState.ABSENT else PersonState.AMBIGUOUS)
    }

    private fun overlap(a: NormalizedBox, b: NormalizedBox): Float {
        val area = (minOf(a.right, b.right) - maxOf(a.left, b.left)).coerceAtLeast(0f) *
            (minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)).coerceAtLeast(0f)
        return area / ((a.right - a.left) * (a.bottom - a.top) + (b.right - b.left) * (b.bottom - b.top) - area)
    }
}

/** Only a fresh, uninterrupted empty scene following a successful displacement can trigger a recall. */
internal class VisionDeparture {
    private var last = -1L
    private var since = -1L
    private var moved = false
    private var spent = false

    fun moved() { moved = true }

    fun take(empty: Boolean, captured: Long, now: Long): Boolean {
        if (!moved || spent) return false
        if (captured <= last || now - captured !in 0L..500L || !empty) {
            last = maxOf(last, captured)
            since = -1
            return false
        }
        if (since < 0 || captured - last > 500) since = captured
        last = captured
        if (captured - since < CLEAR_MS) return false
        spent = true
        return true
    }

    companion object {
        const val CLEAR_MS = 10_000L
    }
}
