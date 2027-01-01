package myicsee.app.camera

import myicsee.app.camera.DvripLightingClient.Change
import myicsee.app.camera.DvripLightingWire.Section
import myicsee.app.camera.OnvifMediaCodec.Direction
import myicsee.core.DetectionKind
import myicsee.core.LocalDetection
import myicsee.core.LocalPersonGate
import myicsee.core.NormalizedBox
import myicsee.core.PersonObservation
import myicsee.core.PersonState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionLightTest {
    private val box = NormalizedBox(.04f, .2f, .25f, .75f)
    private val left = PersonObservation(PersonState.PRESENT, box)
    private val right = PersonObservation(PersonState.PRESENT, NormalizedBox(.78f, .2f, .98f, .75f))

    @Test
    fun requiresOptInAndFourFramesAndOnlyRunsOnce() {
        assertFalse(VisionOptions(alerts = false, follow = false).light)
        val light = VisionLightPolicy(0)
        val gate = LocalPersonGate().apply { start(1) }
        val person = LocalDetection(DetectionKind.PERSON, .95f, box)
        val attempts = (0..12).map { index ->
            val t = index * 250L
            val observation = gate.observe(1, t, t, listOf(person))
            light.observe(observation, t, t)
        }
        assertEquals(listOf(3), attempts.indices.filter { attempts[it] })
        assertTrue(light.current(3100))
        assertFalse(light.current(3501))
    }

    @Test
    fun uncertaintyBetweenConfirmationAndWriteDisarmsTheAttempt() {
        for (state in PersonState.entries) {
            val light = VisionLightPolicy(0)
            assertFalse(light.observe(left, 0, 0))
            assertTrue(light.observe(left, 250, 250))
            assertFalse(light.observe(PersonObservation(state), 500, 500))
            assertFalse(light.current(500))
            assertFalse(light.observe(left, 750, 750))
            assertFalse(light.observe(left, 1000, 1000))
            assertFalse(light.current(1000))
        }
    }

    @Test
    fun staleRepeatedAndPreArmFramesCannotCombineAndArmExpires() {
        val light = VisionLightPolicy(100)
        assertFalse(light.observe(left, 99, 100))
        assertFalse(light.observe(left, 350, 350))
        assertFalse(light.observe(left, 350, 450))
        assertFalse(light.observe(left, 600, 600))
        assertFalse(light.observe(left, 850, 1351))
        assertFalse(light.observe(left, 1400, 1400))
        assertFalse(light.observe(left, 2100, 2100))
        assertFalse(light.observe(left, 2190, 2190))
        assertFalse(light.observe(left, 59850, 59850))
        assertFalse(light.observe(left, 60100, 60100))
        assertFalse(light.current(60100))
    }

    @Test
    fun ignoresQuickReversalFromCameraLagAndFramesBeforeArming() {
        val motion = VisionMotion(100)
        assertNull(motion.step(left, 99, 101))
        assertNull(motion.step(left, 350, 350))
        assertEquals(Direction.LEFT, motion.step(left, 600, 600))
        assertNull(motion.step(right, 2600, 2600))
        assertNull(motion.step(right, 2850, 2850))
        assertNull(motion.step(right, 4100, 4100))
        assertEquals(Direction.RIGHT, motion.step(right, 4350, 4350))
    }

    private class Camera : DvripLightSession.Port {
        override val sid = 17
        var lights = 0
        var channels = 1
        var quick = true
        var updated: () -> Unit = {}
        var state = JSONObject("""{"WhiteLight":{"WorkMode":"Close"},"OneKeyOpenWL":false,"Extra":7}""")

        override fun inputs(seq: Int) = channels

        override fun functions(seq: Int) =
            JSONObject().put("OtherFunction", JSONObject().put("OneKeyOpenWL", quick))

        override fun readConfig(seq: Int, section: Section): Any {
            if (seq == DvripLightSession.Step.QUICK.fresh) updated()
            return if (section == Section.PARAMETERS) JSONObject() else JSONObject(state.toString())
        }

        override fun applyLight(
            packet: ByteArray,
            seq: Int,
            matches: (Any?) -> Boolean,
        ): Change {
            lights++
            state = JSONObject(String(packet, 20, packet.size - 22, Charsets.UTF_8)).getJSONObject("Camera.ParamEx")
            return if (matches(state)) Change.VERIFIED else Change.UNCERTAIN
        }
    }

    @Test
    fun quickLightOnlyTurnsOnAndPreservesDayNightModeAndOtherSettings() {
        val camera = Camera()
        assertEquals(Change.VERIFIED, VisionLightCommand.enable(camera) { true })
        assertEquals(true, DvripQuickLight.value(camera.state))
        assertEquals("Close", DvripWhiteLight.mode(camera.state))
        assertEquals(7, camera.state.getInt("Extra"))
        assertEquals(Change.NOT_SENT, VisionLightCommand.enable(camera) { true })
        assertEquals(1, camera.lights)
    }

    @Test
    fun requiresContinuedPresenceAndExplicitSingleChannelSupport() {
        val cameras = listOf(
            Camera().apply { channels = 2 },
            Camera().apply { quick = false },
            Camera().apply { state.remove("OneKeyOpenWL") },
            Camera().apply { updated = { state.put("OneKeyOpenWL", true) } },
        )
        for (camera in cameras) {
            assertEquals(Change.NOT_SENT, VisionLightCommand.enable(camera) { true })
            assertEquals(0, camera.lights)
        }
        var allowed = true
        val camera = Camera().apply { updated = { allowed = false } }
        assertEquals(Change.NOT_SENT, VisionLightCommand.enable(camera) { allowed })
        assertEquals(0, camera.lights)
    }
    @Test
    fun offRequiresVerifiedActivationAndFiveContinuousSecondsOfFreshEmptyFrames() {
        for (result in Change.entries) {
            val departure = LightDeparture()
            departure.enabled(result)
            val triggers = (0..24).filter { i -> departure.observe(PersonState.ABSENT, 250L * i, 250L * i) }
            assertEquals(if (result == Change.VERIFIED) listOf(20) else emptyList<Int>(), triggers)
            assertEquals(result == Change.VERIFIED, departure.current(6100))
            assertFalse(departure.current(6501))
            assertFalse(departure.observe(PersonState.PRESENT, 6500, 6500))
            assertFalse(departure.current(6500))
        }
    }

    @Test
    fun interruptedEmptyFramesNeverSwitchOffAndTheFinalWriteRechecksOwnership() {
        for (state in PersonState.entries.filter { it != PersonState.ABSENT }) {
            val departure = LightDeparture()
            departure.enabled(Change.VERIFIED)
            for (i in 0..9) assertFalse(departure.observe(PersonState.ABSENT, i * 500L, i * 500L))
            assertFalse(departure.observe(state, 5000, 5000))
            assertFalse(departure.observe(PersonState.ABSENT, 5500, 5500))
            assertFalse(departure.observe(PersonState.ABSENT, 6000, 7000))
            assertFalse(departure.observe(PersonState.ABSENT, 13000, 13000))
        }
        val host = "owned-lamp"
        val token = Any()
        val camera = Camera()
        assertEquals(Change.NOT_SENT, VisionLightCommand.disable(camera) { true })
        assertEquals(Change.VERIFIED, VisionLightCommand.enable(camera) { true })
        VisionLightOwner.take(host, token)
        camera.updated = { VisionLightOwner.cancel(host) }
        assertEquals(Change.NOT_SENT, VisionLightCommand.disable(camera) { VisionLightOwner.holds(host, token) })
        assertEquals(1, camera.lights)
        camera.updated = {}
        assertEquals(Change.VERIFIED, VisionLightCommand.disable(camera) { true })
        assertEquals(false, DvripQuickLight.value(camera.state))
        assertEquals("Close", DvripWhiteLight.mode(camera.state))
        assertEquals(7, camera.state.getInt("Extra"))
    }
}
