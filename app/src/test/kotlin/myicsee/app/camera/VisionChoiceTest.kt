package myicsee.app.camera

import myicsee.core.DetectionKind
import myicsee.core.LocalDetection
import myicsee.core.NormalizedBox
import myicsee.core.PersonState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VisionChoiceTest {
    private fun actor(x: Float) = LocalDetection(DetectionKind.PERSON, .9f, NormalizedBox(x, .1f, x + .15f, .8f))
    private val left = actor(.1f)
    private val right = actor(.75f)
    private val people = listOf(right, left)

    @Test fun optInIsIndependentOfAlertsAndOffByDefault() {
        val defaults = VisionOptions(false, true)
        assertFalse(defaults.choosePerson || defaults.returnHome || defaults.autoOff)
        assertFailsWith<IllegalArgumentException> { VisionOptions(true, false, choosePerson = true) }
        assertFailsWith<IllegalArgumentException> { VisionOptions(false, false, returnHome = true) }
        assertFailsWith<IllegalArgumentException> { VisionOptions(false, true, autoOff = true) }
    }

    @Test fun threeNewFramesRequiredAfterFreshSelectionAndNoSilentSwitch() {
        val tracker = VisionChoice()
        fun sample(t: Long, detections: List<LocalDetection> = people) = tracker.observe(detections, detections, t, t)
        assertEquals(PersonState.AMBIGUOUS, sample(0).state)
        val picked = tracker.offers.first()
        assertEquals(left.box, picked.box)
        assertTrue(tracker.pick(picked, 50))
        assertFalse(tracker.pick(picked, 50))
        assertEquals(PersonState.CONFIRMING, sample(250).state)
        assertEquals(PersonState.CONFIRMING, sample(500, listOf(actor(.11f), right)).state)
        assertEquals(left.box, sample(750).box)
        assertEquals(PersonState.AMBIGUOUS, sample(1000, listOf(right)).state)
        for (t in 1250L..2500L step 250L) assertEquals(PersonState.AMBIGUOUS, sample(t).state)
    }

    @Test fun staleTapsAndExcludedOrOverlappingCandidatesCannotAuthorizeMovement() {
        val tracker = VisionChoice()
        tracker.observe(people, listOf(right), 0, 0)
        assertEquals(right.box, tracker.offers.single().box)
        assertFalse(tracker.pick(tracker.offers.single(), 501))
        tracker.observe(people, people, 550, 550)
        assertTrue(tracker.pick(tracker.offers.first(), 600))
        val close = listOf(left, actor(.15f))
        assertEquals(PersonState.AMBIGUOUS, tracker.observe(close, listOf(left), 750, 750).state)
        assertTrue(tracker.offers.isEmpty())
        tracker.observe(people, people, 1000, 1000)
        assertTrue(tracker.pick(tracker.offers.first(), 1001))
        assertEquals(PersonState.AMBIGUOUS, tracker.observe(people, people, 1501, 1501).state)
        assertEquals(PersonState.UNAVAILABLE, tracker.observe(people, people, 1600, 2200).state)
        assertTrue(tracker.offers.isEmpty())
    }

    @Test fun returnRequiresMovementContinuousClearAndFreshThenCannotRepeat() {
        val departure = VisionDeparture()
        for (t in 0L..12000L step 500L) assertFalse(departure.take(true, t, t))
        departure.moved()
        for (t in 12500L..20000L step 500L) assertFalse(departure.take(true, t, t))
        assertFalse(departure.take(false, 20500, 20500))
        for (t in 21000L..29000L step 500L) assertFalse(departure.take(true, t, t))
        assertFalse(departure.take(true, 29500, 30001))
        for (t in 31000L..40500L step 500L) assertFalse(departure.take(true, t, t))
        assertTrue(departure.take(true, 41000, 41000))
        departure.moved()
        for (t in 41500L..53500L step 500L) assertFalse(departure.take(true, t, t))
    }
}
