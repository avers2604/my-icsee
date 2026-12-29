package myicsee.app.camera

import myicsee.app.camera.DvripLightSession.Action
import myicsee.app.camera.DvripLightingClient.Change
import myicsee.app.camera.DvripLightingWire.Section
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

class DvripSessionTest {
    private class Camera(
        quick: Boolean = true,
    ) : DvripLightSession.Port {
        override val sid = 17
        val frames = mutableListOf<Int>()
        var count: Int? = 1
        var support = true
        var verified = true
        var writes = 0
        var state =
            JSONObject("""{"WhiteLight":{"WorkMode":"Open"},"Keep":1}""").apply {
                if (quick) put("OneKeyOpenWL", false)
            }

        private fun record(
            seq: Int,
            bytes: ByteArray,
            id: Int,
        ) {
            val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(sid, header.getInt(4))
            assertEquals(seq, header.getInt(8))
            assertEquals(id - 1, header.getShort(14).toInt())
            header.putShort(14, id.toShort())
            val reply = DvripLightingWire.read(ByteArrayInputStream(bytes), id, seq)
            frames.add(reply.sequence)
        }

        override fun readConfig(
            seq: Int,
            section: Section,
        ): Any {
            if (seq <= 2) {
                record(seq, DvripLightingWire.encode(sid, seq, 1042, "{}"), 1043)
            } else {
                assertEquals(Section.EXTENDED, section)
                record(seq, DvripLightingWire.extendedRead(sid, seq), 1043)
            }
            return if (section == Section.PARAMETERS) JSONObject() else JSONObject(state.toString())
        }

        override fun inputs(seq: Int): Int? {
            record(seq, DvripLightingWire.encodeDiagnosticInfo(sid, false, seq), 1021)
            return count
        }

        override fun functions(seq: Int): Any {
            record(seq, DvripLightingWire.encodeAbility(sid, seq), 1361)
            return JSONObject().put("OtherFunction", JSONObject().put("OneKeyOpenWL", support))
        }

        override fun applyLight(
            packet: ByteArray,
            seq: Int,
            matches: (Any?) -> Boolean,
        ): Change {
            writes++
            record(seq, packet, 1041)
            if (verified) {
                state =
                    JSONObject(String(packet, 20, packet.size - 22, Charsets.UTF_8)).getJSONObject("Camera.ParamEx")
            }
            val read = readConfig(seq + 1, Section.EXTENDED)
            return if (matches(read)) Change.VERIFIED else Change.UNCERTAIN
        }
    }

    @Test
    fun usesFreshSettingsAndDistinctCorrelatedFramesThroughVerification() {
        for ((action, last) in listOf(Action.QUICK to 9, Action.MODE to 8, Action.MODE to 7)) {
            val camera = Camera(last != 7)
            val result =
                DvripLightSession.run(camera) {
                    camera.state.put("Keep", 42)
                    action
                }
            assertEquals(Change.VERIFIED, result.outcome)
            assertEquals(1, camera.writes)
            assertEquals((1..last).toList(), camera.frames)
            assertEquals(42, camera.state.getInt("Keep"))
            assertEquals(if (action == Action.QUICK) "Open" else "Close", DvripWhiteLight.mode(camera.state))
            if (last != 7) assertEquals(action == Action.QUICK, DvripQuickLight.value(camera.state))
        }
    }

    @Test
    fun refusesAmbiguousInputsAndNeverFallsBackToAnotherChannel() {
        for (reported in listOf(null, 2)) {
            val camera = Camera().apply { this.count = reported }
            val result = DvripLightSession.run(camera) { error("must stay read-only") }
            assertTrue(result.ambiguous)
            assertNull(result.outcome)
            assertEquals(0, camera.writes)
        }
        for (action in Action.entries) {
            val camera = Camera()
            val result =
                DvripLightSession.run(camera) {
                    camera.count = 2
                    action
                }
            assertEquals(Change.NOT_SENT, result.outcome)
            assertEquals(0, camera.writes)
        }
    }

    @Test
    fun changedStateOrLostCapabilityPreventsWritesAndBadReadbackNeverRetries() {
        val camera = Camera()
        val stale =
            DvripLightSession.run(camera) {
                camera.state.put("OneKeyOpenWL", true)
                Action.QUICK
            }
        assertEquals(Change.NOT_SENT, stale.outcome)
        val unsupported =
            DvripLightSession.run(camera) {
                camera.support = false
                Action.QUICK
            }
        assertEquals(Change.NOT_SENT, unsupported.outcome)
        assertEquals(0, camera.writes)
        camera.verified = false
        assertEquals(Change.UNCERTAIN, DvripLightSession.run(camera) { Action.MODE }.outcome)
        assertEquals(1, camera.writes)
    }

    @Test
    fun typedReadDoesNotBroadenGenericOrArchiveCommands() {
        assertThrows(IOException::class.java) { DvripLightingWire.encode(17, 9, 1042, "{}") }
        assertThrows(IOException::class.java) { DvripLightingWire.extendedRead(17, 10) }
        assertThrows(IOException::class.java) { DvripLightingWire.encodeDiagnosticInfo(17, true, 5) }
        val probe = DvripLightingWire.encodeSystemInfo(17)
        val header = ByteBuffer.wrap(probe).order(ByteOrder.LITTLE_ENDIAN)
        header.putShort(14, 1021)
        val compat = DvripCompatTransport.negotiate(ByteArrayInputStream(probe), ByteArrayOutputStream(), 17)
        val req = compat.encode(DvripLightingWire.extendedRead(17, 9))
        assertEquals(10, ByteBuffer.wrap(req).order(ByteOrder.LITTLE_ENDIAN).getInt(8))
    }

    @Test
    fun decisionIsSingleUseAndExpiresEvenIfUiCallbackWasQueued() {
        var clock = 0L
        val choice = DvripDecision<Int> { clock }
        assertTrue(choice.send(3))
        assertFalse(choice.send(4))
        assertEquals(3, choice.await {})
        assertFalse(choice.send(5))
        val late = DvripDecision<Int> { clock }
        clock = TimeUnit.SECONDS.toNanos(15)
        assertFalse(late.send(3))
        assertThrows(DvripDecision.Expired::class.java) { late.await {} }
        val cancelled = DvripDecision<Int>()
        cancelled.close()
        assertFalse(cancelled.send(1))
        assertThrows(DvripDecision.Expired::class.java) { cancelled.await {} }
    }

    @Test
    fun networkLossAtConfirmationNeverStartsSecondPhase() {
        val camera = Camera()
        val choice = DvripDecision<Action>()
        assertTrue(choice.send(Action.QUICK))
        assertThrows(IOException::class.java) {
            DvripLightSession.run(camera) {
                choice.await { throw IOException("network lost") }
            }
        }
        assertEquals((1..4).toList(), camera.frames)
        assertEquals(0, camera.writes)
    }
}
