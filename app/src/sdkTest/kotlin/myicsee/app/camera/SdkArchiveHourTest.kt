package myicsee.app.camera

import myicsee.core.AlarmEvent
import myicsee.core.AlarmHistory
import myicsee.core.AlarmKind
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SdkArchiveHourTest {
    private val start = LocalDateTime.of(2026, 12, 31, 23, 0)
    private fun range(from: Int, to: Int) = SdkMediaRange(start.plusSeconds(from.toLong()), start.plusSeconds(to.toLong()))

    @Test fun cursorDoesNotCutOffMaterialBeforeRequestedTime() {
        val hour = SdkArchiveHour(start.plusSeconds(667), listOf(range(600, 800), range(30, 250)))
        assertEquals(667, hour.initial)
        assertEquals("23:11:07", hour.label(hour.initial))
        assertEquals(range(600, 800), hour.selected(600, false))
        assertEquals(range(30, 40), hour.selected(30, true))
        assertNull(hour.selected(250, false))
    }

    @Test fun previewStopsAtRecordingEndOrAfterTenSeconds() {
        val hour = SdkArchiveHour(start, listOf(range(3530, 3600)))
        assertEquals(range(3550, 3560), hour.selected(3550, true))
        assertEquals(range(3599, 3600), hour.selected(3599, true))
        assertEquals(range(3550, 3600), hour.selected(3550, false))
        assertEquals("00:00:00", hour.label(3600))
        assertNull(hour.selected(3600, true))
        assertNull(hour.selected(-1, false))
        assertNull(hour.selected(Int.MAX_VALUE, true))
    }

    @Test fun rejectsRangesOutsideHourAndStopsAtFirstOverlapBoundary() {
        val hour = SdkArchiveHour(start, listOf(
            range(-60, 2), range(3550, 3601), range(20, 200), range(20, 200), range(30, 35),
        ))
        assertEquals(listOf(range(20, 200), range(30, 35)), hour.intervals)
        assertEquals(range(30, 35), hour.selected(30, false))
        assertEquals(range(35, 200), hour.selected(35, false))
        assertNull(hour.selected(0, false))
        assertNull(hour.selected(3555, false))
    }

    @Test fun staleSelectionCannotOpenAShortenedOrDifferentRecording() {
        val hour = SdkArchiveHour(start, listOf(range(10, 30), range(40, 100)))
        assertTrue(hour.stillAvailable(range(10, 30)))
        assertTrue(hour.stillAvailable(range(12, 22)))
        assertFalse(hour.stillAvailable(range(12, 31)))
        assertFalse(hour.stillAvailable(range(20, 70)))
        assertFalse(hour.stillAvailable(range(35, 40)))
        assertFalse(hour.stillAvailable(range(3610, 3630)))
    }

    @Test fun eventsAreScopedByChannelAndPhoneHourAndRemainVisibleInGaps() {
        val hour = SdkArchiveHour(start, emptyList())
        val received = Instant.parse("2026-12-31T20:59:59.600Z").toEpochMilli()
        val event = AlarmEvent(1, AlarmKind.HUMAN, true, received)
        val rows = listOf(
            event.copy(channel = 0), event.copy(channel = null), event, event.copy(receivedAtMs = received + 400),
            event.copy(receivedAtMs = received - 3600000), event.copy(receivedAtMs = received - 2345, active = false),
        )
        val zone = ZoneId.of("Europe/Moscow")
        assertEquals(listOf(
            SdkArchiveHour.Marker(3597, AlarmKind.HUMAN, false),
            SdkArchiveHour.Marker(3599, AlarmKind.HUMAN, true),
        ), hour.markers(rows, 1, received + 500, zone))
        assertTrue(hour.markers(rows, 1, received + 500, ZoneOffset.UTC).isEmpty())
        assertTrue(hour.markers(rows, 1, received + AlarmHistory.AGE + 1000, zone).isEmpty())
        assertTrue(hour.markers(rows, -1, received + 500, zone).isEmpty())
        assertTrue(hour.markers(rows, 64, received + 500, zone).isEmpty())
        assertNull(hour.selected(3599, true))
    }
}
