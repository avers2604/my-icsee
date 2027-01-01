package myicsee.app.camera

import myicsee.app.R
import myicsee.core.DetectionZones
import myicsee.core.LocalDetection
import myicsee.core.PersonObservation
import myicsee.core.PersonState
import myicsee.core.PhoneSignal

internal fun PhoneSignal.visionTitle(): Int = when (this) {
    PhoneSignal.PERSON -> R.string.vision28_person
    PhoneSignal.CROSSING -> R.string.vision28_crossed
    PhoneSignal.DWELL -> R.string.vision28_stayed
    PhoneSignal.ANIMAL -> R.string.vision28_animal
    PhoneSignal.VEHICLE -> R.string.vision28_vehicle
    PhoneSignal.UNATTENDED_BAG -> R.string.conditions29_title
}

internal data class VisionEventOptions(
    val animals: Boolean = false,
    val vehicles: Boolean = false,
    val crossingAt: Int? = null,
    val dwell: Boolean = false,
    val clips: Boolean = false,
    val unattended: Boolean = false,
) {
    init {
        require(crossingAt == null || crossingAt in 10..90)
    }
}

// Zero-based IDs from labelmap.txt inside the SHA-pinned EfficientDet Lite0 asset.
// Deliberately separate from LocalPersonGate. Objects cannot enter the motor or light paths.
internal fun cocoSignal(category: Float): PhoneSignal? {
    if (!category.isFinite() || category.toInt().toFloat() != category) return null
    return when (category.toInt()) {
        2, 3, 5, 7 -> PhoneSignal.VEHICLE // car, motorcycle, bus, truck
        26, 30, 32 -> PhoneSignal.UNATTENDED_BAG // backpack, handbag, suitcase
        in 15..24 -> PhoneSignal.ANIMAL // bird through giraffe
        else -> null
    }
}

internal data class VisionObject(val category: Int, val detection: LocalDetection)

private const val MAX_AGE = 500L
private const val EMPTY_MS = 2_000L
private const val STAY_MS = 10_000L
private const val DEAD_BAND = .04f
private const val MIN_SCORE = .70f

/** One alert per occupancy. No time spent offline, in a blind zone or uncertain counts as empty. */
private class Occupancy {
    private var armed = true
    private var emptySince = -1L
    private var next = 0L

    fun interrupt() {
        emptySince = -1L
    }

    fun sample(empty: Boolean, present: Boolean, at: Long): Boolean {
        if (empty) {
            if (emptySince < 0) emptySince = at
            if (at - emptySince >= EMPTY_MS) armed = true
        } else {
            interrupt()
        }
        if (!present || !armed) return false
        armed = false
        if (at < next) return false
        next = at + 10_000L
        return true
    }
}

private class ObjectGate(private val kind: PhoneSignal) {
    private val occupancy = Occupancy()
    private var previous: VisionObject? = null
    private var count = 0

    fun interrupt() {
        occupancy.interrupt()
        count = 0
        previous = null
    }

    fun sample(items: List<VisionObject>, zones: DetectionZones, at: Long): Boolean {
        var candidate: VisionObject? = null
        for (item in items) {
            if (cocoSignal(item.category.toFloat()) != kind || item.detection.confidence < MIN_SCORE) continue
            if (zones.filter(listOf(item.detection)).isNullOrEmpty()) continue
            if (candidate != null) {
                interrupt()
                return false
            }
            candidate = item
        }
        val last = previous
        previous = candidate
        count = when {
            candidate == null -> 0
            last == null || last.category != candidate.category -> 1
            else -> {
                val a = last.detection.box
                val b = candidate.detection.box
                val w = minOf(a.right, b.right) - maxOf(a.left, b.left)
                val h = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
                val area = (a.right - a.left) * (a.bottom - a.top) + (b.right - b.left) * (b.bottom - b.top)
                if (w > 0 && h > 0 && w * h >= .25f * area) minOf(count + 1, 3) else 1
            }
        }
        return occupancy.sample(candidate == null, count >= 3, at)
    }
}

/** Crossing uses the centre of one continuously confirmed person in the original frame.
 * Two samples beyond the dead band must confirm both sides. A gap forgets the trajectory. */
private class Crossing(private val x: Float) {
    private var side = 0
    private var candidate = 0
    private var next = 0L

    fun interrupt() {
        candidate = 0
        side = 0
    }

    fun sample(center: Float, at: Long): Boolean {
        val current = when {
            center < x - DEAD_BAND -> -1
            center > x + DEAD_BAND -> 1
            else -> 0
        }
        val stable = candidate == current && current != 0
        candidate = current
        if (!stable) return false
        val crossed = side != 0 && current != side
        side = current
        if (!crossed || at < next) return false
        next = at + 10_000L
        return true
    }
}

internal class VisionEventPolicy(private val options: VisionEventOptions) {
    private val animals = if (options.animals) ObjectGate(PhoneSignal.ANIMAL) else null
    private val bag = if (options.unattended) ForgottenBag() else null
    private val vehicles = if (options.vehicles) ObjectGate(PhoneSignal.VEHICLE) else null
    private val crossing = options.crossingAt?.let { Crossing(it / 100f) }
    private val presence = Occupancy()
    private val stay = Occupancy()
    private var arrived = -1L
    private var last = -1L

    fun observe(
        person: PersonObservation,
        objects: List<VisionObject>,
        zones: DetectionZones,
        captured: Long,
        now: Long,
        unoccupied: Boolean = person.state == PersonState.ABSENT,
        emit: (PhoneSignal) -> Unit,
    ) {
        val fresh = captured >= 0L && captured > last && captured <= now && now - captured <= MAX_AGE
        if (!fresh || captured - last > MAX_AGE) {
            bag?.interrupt()
            animals?.interrupt()
            vehicles?.interrupt()
            presence.interrupt()
            stay.interrupt()
            crossing?.interrupt()
            arrived = -1L
        }
        if (!fresh) return
        last = captured
        val empty = person.state == PersonState.ABSENT
        val box = person.box?.takeIf { person.state == PersonState.PRESENT }
        if (presence.sample(empty, box != null, captured)) emit(PhoneSignal.PERSON)
        if (box != null) {
            if (arrived < 0L) arrived = captured
            if (crossing?.sample((box.left + box.right) / 2f, captured) == true) emit(PhoneSignal.CROSSING)
        } else {
            crossing?.interrupt()
            arrived = -1L
        }
        if (options.dwell && stay.sample(empty, arrived >= 0L && captured - arrived >= STAY_MS, captured)) {
            emit(PhoneSignal.DWELL)
        }
        if (bag?.sample(objects, zones, box, empty && unoccupied, captured) == true) emit(PhoneSignal.UNATTENDED_BAG)
        if (animals?.sample(objects, zones, captured) == true) emit(PhoneSignal.ANIMAL)
        if (vehicles?.sample(objects, zones, captured) == true) emit(PhoneSignal.VEHICLE)
    }
}
