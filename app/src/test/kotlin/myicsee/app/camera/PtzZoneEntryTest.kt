package myicsee.app.camera

import myicsee.app.camera.OnvifMediaCodec.Preset
import myicsee.core.NormalizedBox
import myicsee.core.PersonObservation
import myicsee.core.PersonState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PtzZoneEntryTest {
    private val zone = PtzZoneLink("motor", 0, 0, NormalizedBox(.1f, .1f, .7f, .7f))
    private val door = PtzZonePosition(zone, Preset("door", "Front door"))
    private val person = PersonObservation(PersonState.PRESENT, NormalizedBox(.3f, .3f, .45f, .6f))
    private val absent = PersonObservation(PersonState.ABSENT)
    private val ambiguous = PersonObservation(PersonState.AMBIGUOUS)
    private val confirming = PersonObservation(PersonState.CONFIRMING)

    private fun ready(vararg positions: PtzZonePosition): PtzZoneEntry {
        val gate = PtzZoneEntry(0L, positions.toList())
        assertNull(gate.observe(absent, 100, 120))
        assertNull(gate.observe(absent, 300, 320))
        assertNull(gate.observe(confirming, 500, 520))
        assertNull(gate.observe(confirming, 700, 720))
        assertNull(gate.observe(person, 900, 920))
        return gate
    }

    @Test
    fun noTriggerForPersonAlreadyPresentOrUnconfirmed() {
        val gate = PtzZoneEntry(0L, listOf(door))
        for (frame in 1L..8L) assertNull(gate.observe(person, frame, frame))
        assertNull(gate.observe(absent, 10, 10))
        assertNull(gate.observe(confirming, 100, 100))
        assertNull(gate.observe(person, 200, 200))
        assertNull(gate.observe(person, 400, 400))
    }

    @Test
    fun onlyOneConfirmedEntryMayBeConsumedOnce() {
        val gate = ready(door)
        assertSame(door, gate.observe(person, 1100, 1120))
        assertFalse(gate.take(door, 900, 1120))
        assertTrue(gate.take(door, 1100, 1120))
        assertFalse(gate.take(door, 1100, 1120))
        assertNull(gate.observe(person, 1200, 1210))
    }

    @Test
    fun staleIncreasingAndOutOfOrderObservationsCannotCarryApproval() {
        val gate = ready(door)
        assertNull(gate.observe(person, 1100, 1601))
        assertNull(gate.observe(person, 1600, 1601))
        assertNull(ready(door).observe(person, 900, 910))
        assertNull(ready(door).observe(person, 1600, 1601))
        assertNull(ready(door).observe(person, 1100, 1099))
    }

    @Test
    fun repeatedOrMissingLinksAndMultiplePeopleDoNotMoveCamera() {
        val another = PtzZonePosition(zone, Preset("another", "Other"))
        assertNull(ready(door, another).observe(person, 1100, 1120))
        assertNull(ready().observe(person, 1100, 1120))
        val gate = ready(door)
        assertNull(gate.observe(ambiguous, 1100, 1120))
        assertNull(gate.observe(person, 1300, 1320))
        assertNull(gate.observe(person, 1500, 1520))
    }

    @Test
    fun stopDeadlineAndNetworkCheckPreemptAnUnsentMovement() {
        val gate = ready(door)
        assertSame(door, gate.observe(person, 1100, 1120))
        assertTrue(gate.expired(PtzZoneEntry.ARM_MS))
        assertFalse(gate.fresh(1100, 1601))
        val guard = PtzManualMove({ gate.fresh(1100, 1140) }) { error("Never sent") }
        gate.close()
        assertFalse(gate.take(door, 1100, 1140))
        assertThrows(IOException::class.java, guard::checkDispatch)
        assertFalse(guard.finish())
    }

    @Test
    fun retiringTheSessionAfterConsentBlocksDispatchAndNeverReplaysTheRequest() {
        val gate = ready(door)
        assertSame(door, gate.observe(person, 1100, 1120))
        assertTrue(gate.take(door, 1100, 1120))
        val guard = PtzManualMove({ gate.fresh(1100, 1130) }) { error("Unsent command must not send Stop") }
        gate.close()
        guard.cancel()
        assertThrows(IOException::class.java, guard::checkDispatch)
        assertFalse(guard.finish())
        assertNull(gate.observe(person, 1200, 1210))
        assertFalse(gate.take(door, 1200, 1210))
    }

    @Test
    fun twoQualitiesAreAllowedButHiddenLensOrDifferentMotorRejectsAutomation() {
        fun profile(id: String, motor: String, source: String) =
            OnvifMediaCodec.Profile(id, "", "H264", 640, 480, motor, source)
        val main = profile("m", "motorA", "lens1")
        val sub = profile("s", "", "lens1")
        val blind = profile("b", "motorA", "")
        assertTrue(OnvifPtz.singleSource(listOf(main, sub), main))
        assertFalse(OnvifPtz.singleSource(listOf(main, blind), main))
        assertFalse(OnvifPtz.singleSource(listOf(blind), blind))
        assertFalse(OnvifPtz.singleSource(listOf(main, profile("z", "motorB", "lens1")), main))
        assertFalse(OnvifPtz.singleSource(listOf(main, profile("z", "motorA", "lens2")), main))
    }

    @Test
    fun requireConfirmedIdleFirmwareAndExclusiveMotorControl() {
        assertTrue(PtzZoneEntry.allowAutomatic(true, 0))
        assertFalse(PtzZoneEntry.allowAutomatic(false, 0))
        listOf(null, 1, 2, -1).forEach { assertFalse(PtzZoneEntry.allowAutomatic(true, it)) }
        assertThrows(IllegalArgumentException::class.java) {
            VisionOptions(false, true, PtzZoneRequest(0, true))
        }
    }
}
