package myicsee.app.camera

import myicsee.app.camera.OnvifMediaCodec.Direction
import myicsee.core.DetectionZones
import myicsee.core.LocalPersonGate
import myicsee.core.NormalizedBox
import myicsee.core.PersonObservation
import myicsee.core.PersonState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneVisionTest {
    private val left = PersonObservation(PersonState.PRESENT, NormalizedBox(.01f, .3f, .23f, .74f))
    private val right = PersonObservation(PersonState.PRESENT, NormalizedBox(.79f, .3f, .95f, .74f))

    @Test
    fun portraitAndLandscapeLetterboxingAreUndoneBeforeFiltering() {
        val coords = floatArrayOf(.25f, .25f, .75f, .75f)
        val landscape = VisionInput(320, 160).person(0f, .96f, coords)
        val portrait = VisionInput(160, 320).person(0f, .96f, coords)
        assertEquals(NormalizedBox(.25f, 0f, .75f, 1f), landscape?.box)
        assertEquals(NormalizedBox(0f, .25f, 1f, .75f), portrait?.box)
    }

    @Test
    fun acceptOutputFromPinnedModelAndRejectDogInvalidScoresAndPadding() {
        val shape = VisionInput(320, 320)
        val coords = floatArrayOf(.03240064f, .07322559f, 1.0024031f, .9267744f)
        val detection = checkNotNull(shape.person(0f, .96875f, coords))
        assertEquals(1f, detection.box.bottom)
        assertNull(shape.person(17f, .98f, coords))
        assertNull(shape.person(0f, Float.NaN, coords))
        assertNull(shape.person(0f, .03f, coords))
        assertNull(shape.person(0f, .97f, floatArrayOf(0f, 1f, 0f, Float.NaN)))
        assertNull(VisionInput(320, 160).person(0f, .91f, floatArrayOf(.01f, .1f, .20f, .2f)))
    }

    @Test
    fun frameConfirmationAndExclusionsPrecedePan() {
        val shape = VisionInput(320, 320)
        val box = checkNotNull(left.box)
        val detection = checkNotNull(shape.person(0f, .91f, floatArrayOf(box.top, box.left, box.bottom, box.right)))
        val gate = LocalPersonGate().apply { start(1) }
        val zones = DetectionZones(exclusions = listOf(box))
        val hidden = checkNotNull(zones.filter(listOf(detection)))
        assertEquals(PersonState.ABSENT, gate.observe(1, 1, 1, hidden).state)
        val pan = VisionMotion(0)
        val people = listOf(detection)
        for (now in listOf(100L, 350L, 600L)) {
            assertNull(pan.step(gate.observe(1, now, now, people), now, now))
        }
        assertEquals(Direction.LEFT, pan.step(gate.observe(1, 850, 900, people), 850, 900))
    }

    @Test
    fun noMovementOnStaleFramesMultipleSubjectsOrDirectionChange() {
        val pan = VisionMotion(100)
        assertNull(pan.step(left, 100, 101))
        assertNull(pan.step(left, 100, 200))
        assertNull(pan.step(left, 210, 210))
        assertNull(pan.step(right, 300, 300))
        assertNull(pan.step(PersonObservation(PersonState.AMBIGUOUS), 400, 401))
        assertNull(pan.step(right, 600, 600))
        assertNull(pan.step(right, 800, 1301))
        assertNull(pan.step(right, 1450, 1450))
        assertEquals(Direction.RIGHT, pan.step(right, 1600, 1640))
        assertNull(pan.step(right, 1800, 1900))
        assertNull(pan.step(right, 2000, 2010))
        assertTrue(pan.expired(60100))
    }

    @Test
    fun physicalStepsAreBoundedEvenIfAPersonStaysAtAnEdge() {
        val pan = VisionMotion(0)
        for (index in 0..5) {
            val t = 2500L * index
            assertFalse(pan.expired(t))
            assertNull(pan.step(left, t, t))
            assertEquals(Direction.LEFT, pan.step(left, t + 250, t + 260))
        }
        assertTrue(pan.expired(16000))
        assertNull(pan.step(right, 16000, 16000))
        assertNull(pan.step(right, 16250, 16250))
    }
}
