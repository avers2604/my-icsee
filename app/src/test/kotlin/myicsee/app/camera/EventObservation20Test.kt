package myicsee.app.camera

import myicsee.core.ObservationPolicy
import org.junit.Test
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EventObservation20Test {
    @Test
    fun lastHeartbeatFitsOneHourAndSequenceDoesNotWrap() {
        val last = ObservationPolicy.MAX_ALARM_SEQUENCE
        val packet = DvripLightingWire.encodeAlarm(7, last, false)
        val header = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(last, header.getInt(8))
        assertEquals(1006, header.getShort(14).toInt())
        assertFailsWith<IOException> { DvripLightingWire.encodeAlarm(7, last + 1, false) }
        assertFailsWith<IOException> { DvripLightingWire.encodeAlarm(7, last, true) }
        assertFailsWith<IOException> { DvripLightingWire.encodeAlarm(7, 1, false) }
    }
}
