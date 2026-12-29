package myicsee.app

import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import myicsee.app.camera.SavedCamera
import myicsee.core.AlarmEvent
import myicsee.core.AlarmKind

class EventFeed21Test {
    private val zone = ZoneId.of("Europe/Moscow")
    private val t = Instant.parse("2026-12-29T21:00:02Z").toEpochMilli()
    private val entry = SavedCamera("one", "Door", "192.168.10.1", false)
    private val yard = SavedCamera("two", "Yard", "192.168.10.2", true)
    private val person = FeedEntry(entry, AlarmEvent(1, AlarmKind.HUMAN, true, t))
    private val earlier = FeedEntry(yard, AlarmEvent(0, AlarmKind.MOTION, true, t - 10_000))

    @Test
    fun newSignalsRespectSourceDayAndExplicitReview() {
        val reviewed = person.copy(event = person.event.copy(receivedAtMs = t + 2000, reviewed = true))
        val feed = EventFeed(listOf(earlier, reviewed, person), false)
        val days = feed.forTab(FeedTab.NEW, null, zone)
        assertEquals(2, days.size)
        assertEquals(listOf(person, earlier), days.values.flatten())
        assertEquals(listOf(earlier), feed.forTab(FeedTab.NEW, yard.id, zone).values.flatten())
        assertEquals(listOf(reviewed, person, earlier), feed.forTab(FeedTab.ALL, null, zone).values.flatten())
        assertTrue(feed.forTab(FeedTab.MOTION, entry.id, zone).isEmpty())
    }

    @Test
    fun repeatedSignalsRemainIndividuallyReviewableInNew() {
        val start = person.copy(event = person.event.copy(reviewed = true))
        val next = person.copy(event = person.event.copy(receivedAtMs = t + 30_000))
        val feed = EventFeed(listOf(start, next, earlier), false)
        val episode = feed.forTab(FeedTab.PEOPLE, null, zone).values.flatten().single()
        assertEquals(2, episode.episode?.reports)
        assertEquals(listOf(next), feed.forTab(FeedTab.NEW, entry.id, zone).values.flatten())
        assertEquals(1, episode.event.channel)
        assertEquals(t, episode.event.receivedAtMs)
    }

    @Test
    fun listKeysSurviveNewArrivalsReviewAndTimestampCollisions() {
        val rows = listOf(person, person, person.copy(camera = yard), person.copy(event = person.event.copy(channel = null)))
        val keys = feedKeys(rows)
        assertEquals(rows.size, keys.distinct().size)
        val updated = rows.map { it.copy(event = it.event.copy(reviewed = true)) }
        assertEquals(keys, feedKeys(listOf(earlier) + updated).drop(1))
    }
}
