package myicsee.app

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import myicsee.app.camera.SavedCamera
import myicsee.core.AlarmEvent
import myicsee.core.AlarmKind

class EventFeed23Test {
    private val zone = ZoneId.of("Europe/Moscow")
    private val today = LocalDate.of(2026, 12, 30)
    private val prior = today.minusDays(1)
    private val t = Instant.parse("2026-12-29T21:00:00Z").toEpochMilli()
    private val a = SavedCamera("one", "Door", "192.168.10.1", true)
    private val b = SavedCamera("two", "Door", "192.168.10.2", false)
    private val start = FeedEntry(a, AlarmEvent(1, AlarmKind.HUMAN, true, t - 1000))
    private val end = FeedEntry(a, start.event.copy(receivedAtMs = t, active = false))
    private val other = FeedEntry(b, AlarmEvent(null, AlarmKind.MOTION, true, t + 1000, reviewed = true))
    private val feed = EventFeed(listOf(other, end, start), false)

    @Test
    fun menuCountsChangeOneFilterAtATimeEvenWhenNamesMatch() {
        val slice = feed.results(FeedTab.ALL, a.id, today, zone)
        assertEquals(mapOf(today to listOf(end)), slice.rows)
        assertEquals(mapOf(today to 1, prior to 1), slice.byDay)
        assertEquals(mapOf(a.id to 1, b.id to 1), slice.byCamera)
        assertEquals(1, slice.unread)
        assertEquals(listOf(other), feed.results(FeedTab.ALL, b.id, today, zone).rows[today])
        assertEquals(0, feed.results(FeedTab.ALL, b.id, today, zone).unread)
    }

    @Test
    fun episodesCrossingMidnightStayWithTheStartAndRetainTheEnd() {
        val first = feed.results(FeedTab.PEOPLE, a.id, prior, zone)
        val episode = first.rows.getValue(prior).single()
        assertEquals(start.event, episode.event)
        assertEquals(t, episode.episode?.endMs)
        assertEquals(0, first.byDay[today])
        assertTrue(feed.results(FeedTab.PEOPLE, a.id, today, zone).rows.isEmpty())
    }

    @Test
    fun noMatchesRetainOtherOptionsAndResetRestoresAllEvents() {
        val slice = feed.results(FeedTab.NEW, b.id, today, zone)
        assertTrue(slice.rows.isEmpty())
        assertEquals(mapOf(a.id to 1), slice.byCamera)
        assertEquals(mapOf(today to 0, prior to 0), slice.byDay)
        val reset = feed.results(FeedTab.ALL, null, null, zone)
        assertEquals(listOf(other, end, start), reset.rows.values.flatten())
        assertEquals(listOf(today, prior), reset.byDay.keys.toList())
        assertEquals(2, reset.unread)
    }

    @Test
    fun selectedDaySurvivesJournalExpiryWithoutSubstitutingAnotherDay() {
        val remaining = EventFeed(listOf(other), true)
        val slice = remaining.results(FeedTab.ALL, null, prior, zone)
        assertTrue(slice.rows.isEmpty())
        assertEquals(mapOf(today to 1, prior to 0), slice.byDay)
        val utc = feed.results(FeedTab.ALL, null, prior, ZoneId.of("UTC"))
        assertEquals(3, utc.rows.getValue(prior).size)
    }
}
