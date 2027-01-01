package myicsee.app.camera

import myicsee.core.DetectionKind
import myicsee.core.DetectionZones
import myicsee.core.LocalDetection
import myicsee.core.NormalizedBox
import myicsee.core.PersonObservation
import myicsee.core.PersonState
import myicsee.core.PhoneSignal
import kotlin.math.abs

/** Cheap brightness estimate in the detector frame, independent of the phone display setting. */
internal fun frameLuma(pixels: IntArray): Int {
    if (pixels.isEmpty()) return 255
    var total = 0
    var count = 0
    val step = (pixels.size / 512).coerceAtLeast(1)
    for (index in pixels.indices step step) {
        val pixel = pixels[index]
        total += 77 * ((pixel ushr 16) and 255) + 150 * ((pixel ushr 8) and 255) + 29 * (pixel and 255)
        count++
    }
    return total / (256 * count)
}

private val NormalizedBox.w get() = right - left
private val NormalizedBox.h get() = bottom - top
private val NormalizedBox.cx get() = (left + right) * .5f
private val NormalizedBox.cy get() = (top + bottom) * .5f

private fun NormalizedBox.iou(other: NormalizedBox): Float {
    val intersection = (minOf(right, other.right) - maxOf(left, other.left)).coerceAtLeast(0f) *
        (minOf(bottom, other.bottom) - maxOf(top, other.top)).coerceAtLeast(0f)
    return intersection / (w * h + other.w * other.h - intersection)
}

/** Worker-local evidence for display and notifications only. Brightness is not a clock.
 * Hysteresis keeps passing headlights from switching the score threshold every frame. */
internal class VisionConditions(private val weather: Boolean, private val lowLight: Boolean) {
    private var last = -1L
    private var dark = false
    private var changes = 0
    private var consecutive = 0
    private var since = -1L
    private var previous: NormalizedBox? = null
    private var dx = 0f
    private var dy = 0f

    private fun reset() {
        previous = null
        consecutive = 0
        since = -1L
        dx = 0f
        dy = 0f
    }

    private fun updateLight(luma: Int) {
        if (!lowLight) return
        val switching = if (dark) luma >= 84 else luma <= 56
        changes = if (switching) changes + 1 else 0
        if (changes >= 4) {
            dark = !dark
            changes = 0
            reset()
        }
    }

    private fun coherent(box: NormalizedBox): Boolean {
        val prev = previous ?: return false
        if (prev.iou(box) < .42f || box.h / prev.h !in .75f..1.33f || box.w / prev.w !in .72f..1.39f) return false
        // Reject boxes jumping back and forth, while accepting smooth translation.
        val mx = (box.cx - prev.cx) / prev.w
        val my = (box.cy - prev.cy) / prev.h
        if (weather && (mx * dx < -.012f || my * dy < -.012f)) return false
        dx = mx
        dy = my
        return true
    }

    fun observe(
        base: PersonObservation,
        people: List<LocalDetection>,
        luma: Int,
        captured: Long,
        now: Long,
    ): PersonObservation {
        val fresh = captured >= 0 && captured > last && now - captured in 0L..500L
        if (!fresh || captured - last > 500L) {
            reset()
            changes = 0
            dark = false
        }
        if (!fresh) return PersonObservation(PersonState.UNAVAILABLE)
        last = captured
        updateLight(luma)
        if (!weather && !dark) return base
        if (people.size != 1 || base.state == PersonState.UNAVAILABLE || base.state == PersonState.AMBIGUOUS) {
            reset()
            return if (people.size > 1) PersonObservation(PersonState.AMBIGUOUS) else base
        }
        val detection = people.single()
        val box = detection.box
        val threshold = if (dark) .65f else .75f
        if (detection.kind != DetectionKind.PERSON || detection.confidence !in threshold..1f ||
            box.w < .018f || box.h < .065f || box.w / box.h !in .12f..1.7f
        ) {
            reset()
            return PersonObservation(PersonState.CONFIRMING)
        }
        if (!coherent(box)) {
            reset()
            since = captured
        }
        previous = box
        consecutive = (consecutive + 1).coerceAtMost(5)
        val confirmed = if (dark) {
            consecutive >= 5 && captured - since >= 900L
        } else {
            base.state == PersonState.PRESENT && consecutive >= 4 && captured - since >= 650L
        }
        return if (confirmed) PersonObservation(PersonState.PRESENT, box) else PersonObservation(PersonState.CONFIRMING)
    }
}

/** One unambiguous bag, one fixed viewpoint. Require a person nearby first.
 * Absence of a person anywhere in the raw image is necessary. Excluding the
 * owner with a zone is not proof of departure. Brief detection dropouts are tolerated
 * only in a fresh feed, with at least 85% of the observations matching the anchor. */
internal class ForgottenBag {
    private var anchor: VisionObject? = null
    private var appeared = -1L
    private var associated = 0
    private var seenAt = -1L
    private var hits = 0
    private var frames = 0
    private var lastNear = -1L
    private var alone = -1L
    private var last = -1L

    fun interrupt() {
        anchor = null
        appeared = -1L
        associated = 0
        seenAt = -1L
        hits = 0
        frames = 0
        lastNear = -1L
        alone = -1L
    }

    private fun near(person: NormalizedBox, bag: NormalizedBox): Boolean {
        val margin = (person.h * .3f).coerceIn(.04f, .18f)
        return bag.cx in (person.left - margin)..(person.right + margin) &&
            bag.cy in (person.top - margin)..(person.bottom + margin)
    }

    private fun same(a: VisionObject, b: VisionObject): Boolean {
        val first = a.detection.box
        val current = b.detection.box
        return a.category == b.category && first.iou(current) >= .6f &&
            abs(first.cx - current.cx) <= minOf(.025f, first.w * .2f) &&
            abs(first.cy - current.cy) <= minOf(.025f, first.h * .2f)
    }

    fun sample(
        objects: List<VisionObject>,
        zones: DetectionZones,
        person: NormalizedBox?,
        empty: Boolean,
        at: Long,
    ): Boolean {
        val fresh = at >= 0L && at > last
        if (!fresh || at - last > 500L) interrupt()
        if (!fresh) return false
        last = at
        val bag = objects.singleOrNull {
            cocoSignal(it.category.toFloat()) == PhoneSignal.UNATTENDED_BAG &&
                it.detection.kind == DetectionKind.OTHER &&
                !zones.filter(listOf(it.detection)).isNullOrEmpty()
        }
        if (bag == null || bag.detection.confidence !in .7f..1f ||
            bag.detection.box.w < .035f || bag.detection.box.h < .035f
        ) {
            val missing = objects.none { cocoSignal(it.category.toFloat()) == PhoneSignal.UNATTENDED_BAG }
            if (missing && alone >= 0 && empty && person == null && at - seenAt <= 750L) {
                frames++
            } else {
                interrupt()
            }
            return false
        }
        if (alone >= 0 && at - seenAt > 1000L) interrupt()
        val prior = anchor
        if (prior == null || !same(prior, bag)) {
            interrupt()
            anchor = bag
            appeared = at
        }
        seenAt = at
        if (!empty || person != null) {
            alone = -1
            frames = 0
            hits = 0
            // A passer-by must not claim an object already present in the scene.
            if (associated == 0 && at - appeared > 2_000L) return false
            if (person != null && near(person, bag.detection.box)) {
                if (at - lastNear > 500L) associated = 0
                lastNear = at
                associated = (associated + 1).coerceAtMost(2)
            } else if (at - lastNear > 4_000L) {
                interrupt()
            }
            return false
        }
        if (associated < 2) {
            associated = 0
            return false
        }
        if (alone < 0L) {
            if (at - lastNear > 4_000L) {
                interrupt()
                return false
            }
            alone = at
        }
        frames++
        hits++
        if (at - alone < 30_000L) return false
        if (hits * 100L < frames * 85L) {
            interrupt()
            return false
        }
        interrupt()
        return true
    }
}
