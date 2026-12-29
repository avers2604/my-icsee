package myicsee.app.camera

import myicsee.app.camera.OnvifMediaCodec.Direction
import myicsee.app.camera.XmPtzRouting.Query
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class XmPtzRoutingTest {
    private val advertised = JSONObject().put("OtherFunction", JSONObject().put("GetPtzAbility", true))

    private fun motor(
        channel: Any,
        direction: Any,
    ) = JSONObject().put("PtzChannel", channel).put("Direction", direction)

    private fun plan(raw: Any) =
        XmPtzRouting.resolve(true) { _, query ->
            when (query) {
                Query.SYSTEM -> advertised
                Query.MOTOR -> raw
                Query.CHANNELS -> error("Should not override a motor response")
            }
        }

    @Test
    fun dualVideoPicksMotorFromDeviceWithoutUsingVideoIndex() {
        val result = plan(JSONArray().put(motor(0, 0)).put(motor(4, 2)))
        assertEquals(3, result.nextSequence)
        val route = result.motors.single()
        assertEquals(4, route.channel)
        assertTrue(route.allows(Direction.LEFT))
        assertFalse(route.allows(Direction.DOWN))
        assertThrows(IOException::class.java) {
            DvripLightingWire.panSession(12, 3, Direction.DOWN, XmPtzCommand(route))
        }
    }

    @Test
    fun invalidResponsesNeverTurnIntoChannelZero() {
        val invalid =
            listOf(
                motor(0, 0),
                motor(64, 3),
                motor(-1, 3),
                motor(1.1, 3),
                motor(1, "3"),
                motor(2, 4),
                JSONArray().put(motor(2, 1)).put(motor(2, 2)),
                JSONArray(),
                JSONObject().put("Direction", 3),
            )
        invalid.forEach { raw -> assertThrows(XmPtzRouting.Unknown::class.java) { plan(raw) } }
        assertThrows(XmPtzRouting.Unknown::class.java) { XmPtzRouting.resolve(true) { _, _ -> null } }
    }

    @Test
    fun secondReadChecksPerChannelMapWithOrdinaryAndSplitVideo() {
        val seen = mutableListOf<Query>()
        val system = JSONObject().put("OtherFunction", JSONObject().put("MultiChnSplitWindows", 1))
        val response = JSONObject().put("SupportPTZDirectionControl", JSONArray("[0,1,0]"))
        val split =
            XmPtzRouting.resolve(false) { seq, query ->
                seen.add(query)
                assertEquals(seen.size, seq)
                if (seq == 1) system else response
            }
        assertEquals(listOf(Query.SYSTEM, Query.CHANNELS), seen)
        assertEquals(1, split.motors.single().channel)
        assertEquals(3, split.nextSequence)
        val afterMotor =
            XmPtzRouting.resolve(true) { _, query ->
                when (query) {
                    Query.SYSTEM -> advertised
                    Query.MOTOR -> null
                    Query.CHANNELS -> response
                }
            }
        assertEquals(4, afterMotor.nextSequence)
        assertEquals(split.motors, afterMotor.motors)
        assertThrows(XmPtzRouting.Unknown::class.java) {
            XmPtzRouting.resolve(true) { _, _ -> JSONObject().put("SupportPTZDirectionControl", JSONArray("[0,0]")) }
        }
    }

    @Test
    fun singleLensKeepsDeclaredAxisAndLegacyDefault() {
        val other = JSONObject().put("SupportPTZDirectionVerticalControl", true)
        val result =
            XmPtzRouting.resolve(false) { _, query ->
                assertEquals(Query.SYSTEM, query)
                JSONObject().put("OtherFunction", other)
            }
        assertEquals(2, result.nextSequence)
        val route = result.motors.single()
        assertEquals(0, route.channel)
        assertEquals(XmPtzMotor.Source.LEGACY, route.source)
        assertFalse(route.allows(Direction.RIGHT))
        assertTrue(route.allows(Direction.DOWN))
    }

    @Test
    fun everySpeedKeepsChannelStepAndDirectionOnStop() {
        val route = plan(motor(5, 3)).motors.single()
        assertEquals(listOf(1, 3, 6), XmPtzSpeed.entries.map { it.step })
        XmPtzSpeed.entries.forEach { speed ->
            val command = XmPtzCommand(route, speed)
            val start = body(DvripLightingWire.panSession(4, 3, Direction.RIGHT, command)).getJSONObject("OPPTZControl")
            val stop = body(DvripLightingWire.panStop(4, 4, Direction.RIGHT, command)).getJSONObject("OPPTZControl")
            listOf(start, stop).forEach {
                assertEquals("DirectionRight", it.getString("Command"))
                assertEquals(5, it.getJSONObject("Parameter").getInt("Channel"))
                assertEquals(speed.step, it.getJSONObject("Parameter").getInt("Step"))
            }
            assertEquals(-1, stop.getJSONObject("Parameter").getInt("Preset"))
        }
    }

    @Test
    fun probesAreTypedAndRepliesAreBoundToSequence() {
        val bytes = DvripLightingWire.encodePtzQuery(4, 2, Query.CHANNELS)
        val raw = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1362, raw.getShort(14).toInt())
        assertEquals("ChannelSystemFunction", body(bytes).getString("Name"))
        raw.putShort(14, 1363)
        assertEquals(4, DvripLightingWire.read(ByteArrayInputStream(bytes), 1363, 2).session)
        assertThrows(IOException::class.java) { DvripLightingWire.read(ByteArrayInputStream(bytes), 1363, 3) }
        assertThrows(IOException::class.java) { DvripLightingWire.encodePtzQuery(0, 2, Query.CHANNELS) }
        assertThrows(IOException::class.java) { DvripLightingWire.encodePtzQuery(4, 1, Query.MOTOR) }
    }

    private fun body(bytes: ByteArray) = JSONObject(String(bytes, 20, bytes.size - 22, Charsets.UTF_8))

    @Test
    fun severalMotorsRequireSelectionAndHoldItUntilAcknowledgedStop() {
        val routes = plan(JSONArray().put(motor(2, 1)).put(motor(5, 2)))
        val events = LinkedBlockingQueue<String>()
        val listener =
            object : XmPtzSession.Listener {
                override fun ready() {
                    events.add("ready")
                }

                override fun stopped(acknowledged: Boolean) {
                    events.add("stop $acknowledged")
                }

                override fun ended(failure: Exception?) {
                    events.add("end $failure")
                }
            }
        val link =
            object : XmPtzMove.Link {
                override fun send(
                    sequence: Int,
                    direction: Direction?,
                ) {
                    events.add("send $sequence $direction")
                }

                override fun acknowledge(sequence: Int) {
                    events.add("ack $sequence")
                }
            }

        fun expect(event: String) = assertEquals(event, events.poll(3, TimeUnit.SECONDS))
        XmPtzSession({ controller -> controller.connected(link, routes) }, listener, 5000).use { session ->
            session.start()
            expect("ready")
            assertNull(session.selection)
            assertFalse(session.press(Direction.UP))
            assertFalse(session.select(XmPtzMotor.DEFAULT, XmPtzSpeed.NORMAL))
            assertTrue(session.select(routes.motors.last(), XmPtzSpeed.HIGH))
            assertFalse(session.press(Direction.UP))
            assertTrue(session.press(Direction.RIGHT))
            expect("send 3 RIGHT")
            assertFalse(session.select(routes.motors.first(), XmPtzSpeed.NORMAL))
            session.release()
            expect("send 4 null")
            expect("ack 3")
            expect("ack 4")
            expect("stop true")
            assertTrue(session.select(routes.motors.first(), XmPtzSpeed.NORMAL))
        }
        expect("end null")
    }
}
