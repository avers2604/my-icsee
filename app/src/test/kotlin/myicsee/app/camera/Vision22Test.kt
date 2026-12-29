package myicsee.app.camera

import myicsee.core.PersonState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Vision22Test {
    private val gate = VisionAlertPolicy()

    private fun report(state: PersonState, time: Long) = gate.accept(state, time, time)

    private fun emptyFrom(time: Long) {
        for (i in 0L..5L) assertFalse(report(PersonState.ABSENT, time + i * 400L))
    }

    @Test
    fun onlyAConfirmedPersonTriggersAndContinuousPresenceNeverRepeats() {
        assertFalse(report(PersonState.CONFIRMING, 0))
        assertTrue(report(PersonState.PRESENT, 250))
        assertFalse(report(PersonState.PRESENT, 90_251))
        assertFalse(report(PersonState.PRESENT, 180_501))
        emptyFrom(181_000)
        assertTrue(report(PersonState.PRESENT, 183_250))
    }

    @Test
    fun lostFramesAndAmbiguousDetectionsDoNotProveTheAreaCleared() {
        assertTrue(report(PersonState.PRESENT, 0))
        assertFalse(report(PersonState.ABSENT, 1_000))
        assertFalse(report(PersonState.ABSENT, 90_000))
        assertFalse(report(PersonState.PRESENT, 90_250))
        for (i in 0L..4L) assertFalse(report(PersonState.ABSENT, 91_000L + i * 400L))
        assertFalse(report(PersonState.AMBIGUOUS, 93_000))
        assertFalse(report(PersonState.ABSENT, 93_400))
        assertFalse(report(PersonState.PRESENT, 93_800))
        assertFalse(gate.accept(PersonState.ABSENT, 94_000, 95_000))
        assertFalse(report(PersonState.PRESENT, 95_400))
    }

    @Test
    fun weakCandidatesAndStaleFramesCannotRearmAlerts() {
        assertTrue(report(PersonState.PRESENT, 0))
        for (i in 0L..4L) assertFalse(report(PersonState.ABSENT, 90_000 + i * 400L))
        assertFalse(report(PersonState.CONFIRMING, 92_000))
        assertFalse(report(PersonState.ABSENT, 92_250))
        assertFalse(report(PersonState.PRESENT, 92_500))
        for (i in 0L..4L) assertFalse(report(PersonState.ABSENT, 93_000 + i * 400L))
        assertFalse(gate.accept(PersonState.ABSENT, 95_000, 95_501))
        assertFalse(report(PersonState.PRESENT, 95_800))
    }

    @Test
    fun arrivalsDuringCooldownAreNotQueued() {
        assertTrue(report(PersonState.PRESENT, 0))
        emptyFrom(2_000)
        assertFalse(report(PersonState.PRESENT, 5_000))
        assertFalse(report(PersonState.PRESENT, 90_000))
        emptyFrom(90_400)
        assertTrue(report(PersonState.PRESENT, 92_650))
    }

    @Test
    fun economyOnlySlowsEmptyFramesWithoutMotorOrZoneControls() {
        val standard = VisionOptions(alerts = true, follow = false)
        assertFalse(standard.photo)
        assertFalse(standard.economy)
        assertEquals(250L, standard.sampleInterval(PersonState.ABSENT))
        val eco = VisionOptions(alerts = true, follow = false, economy = true)
        assertEquals(400L, eco.sampleInterval(PersonState.ABSENT))
        for (state in PersonState.entries.filterNot { it == PersonState.ABSENT }) {
            assertEquals(250L, eco.sampleInterval(state))
        }
        val follow = VisionOptions(false, true, economy = true)
        val zones = VisionOptions(false, false, PtzZoneRequest(0, false), economy = true)
        assertEquals(250L, follow.sampleInterval(PersonState.ABSENT))
        assertEquals(250L, zones.sampleInterval(PersonState.ABSENT))
    }

    @Test(expected = IllegalArgumentException::class)
    fun noPhotoWithoutNotificationPermissionChoice() {
        VisionOptions(alerts = false, follow = false, photo = true)
    }
}
