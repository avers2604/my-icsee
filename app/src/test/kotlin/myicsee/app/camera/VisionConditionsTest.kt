package myicsee.app.camera

import myicsee.core.DetectionKind
import myicsee.core.DetectionZones
import myicsee.core.LocalDetection
import myicsee.core.LocalPersonGate
import myicsee.core.NormalizedBox
import myicsee.core.PersonObservation
import myicsee.core.PersonState
import myicsee.core.PhoneSignal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VisionConditionsTest {
    private val owner = NormalizedBox(.25f, .25f, .45f, .76f)
    private val confirmed = PersonObservation(PersonState.PRESENT, owner)
    private val empty = PersonObservation(PersonState.ABSENT)
    private val full = DetectionZones()
    private val exclude = DetectionZones(exclusions = listOf(NormalizedBox(.45f, .5f, .7f, .9f)))
    private val bag = VisionObject(26, LocalDetection(DetectionKind.OTHER, .92f, NormalizedBox(.46f, .56f, .57f, .76f)))
    private val bags = listOf(bag)
    private val person = LocalDetection(DetectionKind.PERSON, .91f, owner)

    @Test fun optionalFiltersAndLuggageAreOffByDefault() {
        val options = VisionOptions(false, false)
        assertFalse(options.lowLight || options.weatherFilter || VisionEventOptions().unattended)
        val shape = VisionInput(320, 320)
        val box = floatArrayOf(.1f, .15f, .8f, .9f)
        for (c in listOf(26f, 30f, 32f)) {
            assertEquals(PhoneSignal.UNATTENDED_BAG, cocoSignal(c))
            assertEquals(DetectionKind.OTHER, shape.other(c, .89f, box)?.detection?.kind)
            assertNull(shape.person(c, .89f, box))
        }
        for (c in listOf(25f, 26.1f, 27f, 29f, 31f, 33f)) assertNull(cocoSignal(c))
    }

    @Test fun confirmedBagProducesOneSignalAfterThirtySecondsDespiteOneMiss() {
        val policy = VisionEventPolicy(VisionEventOptions(unattended = true))
        val observed = mutableListOf<Long>()
        for (t in 0L..65000L step 250L) {
            val subject = if (t < 500L) confirmed else empty
            policy.observe(subject, if (t == 4_000L) emptyList() else bags, full, t, t) {
                if (it == PhoneSignal.UNATTENDED_BAG) observed.add(t)
            }
        }
        assertEquals(listOf(30_500L), observed)
    }

    @Test fun oneItemNeedsAnAssociatedOwnerAndFreshStationaryUnoccupiedScene() {
        for (condition in listOf("zone", "occupied", "move", "multiple", "low", "gap", "dropouts", "unrelated", "preexisting")) {
            val gate = ForgottenBag()
            val other = NormalizedBox(.05f, .1f, .14f, .45f)
            val moved = bag.copy(detection = bag.detection.copy(box = NormalizedBox(.6f, .6f, .7f, .8f)))
            for (t in 0L..40000L step 250L) {
                val withOwner = if (condition == "preexisting") t in 3_000L..3_500L else t < 500L
                val nearby = if (condition == "unrelated") other else owner
                if (condition == "gap" && t in 8000L..9000L) continue
                val items = when {
                    condition == "move" && t >= 18_000L -> listOf(moved)
                    condition == "multiple" -> listOf(bag, moved)
                    condition == "low" -> listOf(bag.copy(detection = bag.detection.copy(confidence = .61f)))
                    condition == "dropouts" && t > 500L && t % 1000L == 0L -> emptyList()
                    else -> bags
                }
                val zones = if (condition == "zone") exclude else full
                assertFalse(gate.sample(items, zones, nearby.takeIf { withOwner }, !withOwner && condition != "occupied", t), condition)
            }
        }
    }

    @Test fun nightUsesSustainedDimFramesWithoutChangingTheActuatorGate() {
        assertEquals(255, frameLuma(intArrayOf(-1)))
        assertEquals(0, frameLuma(IntArray(320 * 180)))
        assertEquals(64, frameLuma(IntArray(1024) { 0xff404040.toInt() }))
        val gate = LocalPersonGate().apply { start(1) }
        val conditions = VisionConditions(weather = false, lowLight = true)
        val weak = listOf(person.copy(confidence = .67f))
        fun observe(at: Long, light: Int): PersonState {
            val original = gate.observe(1, at, at, weak)
            assertEquals(PersonState.ABSENT, original.state)
            return conditions.observe(original, weak, light, at, at).state
        }
        repeat(7) { assertTrue(observe(it * 250L, 40) != PersonState.PRESENT) }
        assertEquals(PersonState.PRESENT, observe(1750, 40))
        assertEquals(PersonState.PRESENT, observe(2000, 147))
        assertEquals(PersonState.PRESENT, observe(2250, 72))
        repeat(3) { assertEquals(PersonState.PRESENT, observe(2500 + it * 250L, 99)) }
        assertEquals(PersonState.ABSENT, observe(3250, 99))
    }

    @Test fun noiseFilterRejectsNarrowStreaksAndJitterThenAcceptsSteadyMotion() {
        val filter = VisionConditions(weather = true, lowLight = false)
        fun observe(t: Long, box: NormalizedBox) = filter.observe(
            PersonObservation(PersonState.PRESENT, box), listOf(person.copy(box = box)), 150, t, t,
        ).state
        repeat(5) {
            assertEquals(PersonState.CONFIRMING, observe(it * 250L, NormalizedBox(.2f, .1f, .21f, .7f)))
        }
        repeat(10) { i ->
            val x = .2f + (i % 2) * .045f
            assertEquals(PersonState.CONFIRMING, observe(1250 + i * 250L, NormalizedBox(x, .25f, x + .2f, .76f)))
        }
        for (i in 0..3) {
            val x = .3f + i * .018f
            val state = observe(4500 + i * 250L, NormalizedBox(x, .25f, x + .2f, .76f))
            assertEquals(if (i < 3) PersonState.CONFIRMING else PersonState.PRESENT, state)
        }
        assertEquals(PersonState.UNAVAILABLE, filter.observe(confirmed, listOf(person), 150, 5500, 6001).state)
    }
}
