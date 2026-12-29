package myicsee.app

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.*
import myicsee.app.camera.SavedCamera
import myicsee.core.AlarmEvent
import myicsee.core.AlarmKind

class EventFeedTest {
    @Test fun otherCameraGetsTimeButNeverAnUnverifiedChannel() {
        val a = SavedCamera("one", "Door", "192.168.5.4", true)
        val b = SavedCamera("two", "Yard", "192.168.5.5", false)
        val missing = SavedCamera("three", null, null, false)
        val row = FeedEntry(a, AlarmEvent(1, AlarmKind.HUMAN, true, 120000))
        val choices = row.otherViews(listOf(a, a.copy(id = "alias"), missing, b, b.copy(id = "alias2")))
        assertEquals(1, choices.size)
        assertEquals(b, choices.single().camera)
        assertEquals(row.event.receivedAtMs, choices.single().event.receivedAtMs)
        assertNull(choices.single().event.channel)
        assertEquals(1, row.event.channel)
    }


    @Test fun deviceLocalDaysFilterAndArchiveIdentity() {
        val zone = ZoneId.of("Europe/Moscow")
        val before = Instant.parse("2026-12-17T20:59:59Z").toEpochMilli()
        val a = SavedCamera("one", "Camera", null, false)
        val b = SavedCamera("two", "Camera", null, true)
        val person = FeedEntry(a, AlarmEvent(null, AlarmKind.HUMAN, true, before))
        val motion = FeedEntry(b, AlarmEvent(0, AlarmKind.MOTION, false, before + 1000))
        val end = FeedEntry(a, AlarmEvent(1, AlarmKind.HUMAN, false, before + 2000))
        val feed = EventFeed(listOf(person, motion, end), true)
        val groups = feed.grouped(null, zone)
        assertEquals(listOf(LocalDate.of(2026, 12, 18), LocalDate.of(2026, 12, 17)), groups.keys.toList())
        assertEquals(listOf(end, motion, person), groups.values.flatten())
        assertEquals(listOf(end, person), feed.grouped(AlarmKind.HUMAN, zone).values.flatten())
        assertEquals(1, feed.grouped(null, ZoneId.of("UTC")).size)
        assertTrue(feed.grouped(AlarmKind.OTHER, zone).isEmpty())
        assertNull(groups.values.last().first().event.channel)
        assertEquals("two", groups.values.first()[1].camera.id)
    }
}
