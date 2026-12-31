package myicsee.app.camera

import myicsee.core.DetectionKind
import myicsee.core.DetectionZones
import myicsee.core.NormalizedBox
import myicsee.core.PersonObservation
import myicsee.core.PersonState
import myicsee.core.PhoneSignal
import org.junit.Assert.*
import org.junit.Test

class VisionEvents28Test {
    private val frame = VisionInput(320, 320)
    private val coords = floatArrayOf(.2f, .3f, .7f, .6f)
    private val empty = PersonObservation(PersonState.ABSENT)
    private val observed = mutableListOf<PhoneSignal>()
    private val policy = VisionEventPolicy(VisionEventOptions(true, true, 50, true))

    private fun sample(
        ms: Long,
        x: Float? = null,
        objects: List<VisionObject> = emptyList(),
        delay: Long = 0,
        zones: DetectionZones = DetectionZones(),
    ) {
        val subject = x?.let {
            PersonObservation(PersonState.PRESENT, NormalizedBox(it - .1f, .1f, it + .1f, .6f))
        } ?: empty
        policy.observe(subject, objects, zones, ms, ms + delay) { observed.add(it) }
    }

    @Test fun objectClassesAreNeverPeople() {
        for (c in listOf(2f, 3f, 5f, 7f, 15f, 16f, 17f, 24f)) {
            assertNull(frame.person(c, .98f, coords))
            val obj = checkNotNull(frame.other(c, .98f, coords))
            assertEquals(DetectionKind.OTHER, obj.detection.kind)
            assertEquals(if (c > 7) PhoneSignal.ANIMAL else PhoneSignal.VEHICLE, cocoSignal(c))
        }
        for (c in listOf(0f, 1f, 4f, 8f, 14f, 15.1f, 25f, Float.NaN)) {
            assertNull(frame.other(c, .9f, coords))
        }
    }

    @Test fun threeMatchingSamplesPerGroupAndNoExcludedOrStaleObjects() {
        val car = checkNotNull(frame.other(2f, .9f, coords))
        val pet = checkNotNull(frame.other(16f, .9f, coords))
        val dog = checkNotNull(frame.other(17f, .9f, coords))
        val items = listOf(car, pet)
        val outside = DetectionZones(exclusions = listOf(NormalizedBox(0f, 0f, 1f, 1f)))
        repeat(4) { sample(it * 250L, objects = items, zones = outside) }
        sample(1000L, objects = items, delay = 501)
        sample(1250L, objects = listOf(dog))
        sample(1500L, objects = items)
        sample(1750L, objects = items)
        assertTrue(observed.isEmpty())
        repeat(10) { sample(2000L + it * 250L, objects = items) }
        assertEquals(listOf(PhoneSignal.ANIMAL, PhoneSignal.VEHICLE), observed)
    }

    @Test fun lineRequiresStableSidesAndFreshContinuousFrames() {
        listOf(.40f,.42f,.51f,.56f,.52f,.40f).forEachIndexed { i,x -> sample(i * 250L,x) }
        assertEquals(listOf(PhoneSignal.PERSON), observed)
        sample(1500L, .40f)
        sample(2300L, .58f)
        sample(2550L, .58f)
        assertEquals(listOf(PhoneSignal.PERSON), observed)
        sample(2800L, .51f)
        sample(3050L, .42f)
        sample(3300L, .41f)
        sample(3550L, .57f)
        sample(3800L, .58f)
        assertEquals(listOf(PhoneSignal.PERSON, PhoneSignal.CROSSING), observed)
    }

    @Test fun dwellDoesNotBridgeMissingFramesOrRepeatDuringOneStay() {
        repeat(20) { sample(it * 500L, .5f) }
        repeat(20) { sample(11000L + it * 500L, .5f) }
        assertEquals(listOf(PhoneSignal.PERSON), observed)
        repeat(10) { sample(21000L + it * 500L, .5f) }
        assertEquals(listOf(PhoneSignal.PERSON, PhoneSignal.DWELL), observed)
        repeat(6) { sample(26000L + it * 500L) }
        sample(29000L, .5f)
        assertEquals(PhoneSignal.PERSON, observed.last())
    }

    @Test fun automaticClipsRequireAnUnbrokenBufferAroundTheTrigger() {
        val window = ReplayWindow()
        fun frame(us: Long) = ReplayUnit(byteArrayOf(1), us, true)
        window.add(frame(0), 10)
        val trigger = checkNotNull(window.marker())
        assertFalse(window.spans(trigger))
        window.add(frame(40_000), 10)
        assertTrue(window.spans(trigger))
        window.clear()
        window.add(frame(0), 10)
        window.add(frame(40_000), 10)
        assertFalse(window.spans(trigger))
    }
}
