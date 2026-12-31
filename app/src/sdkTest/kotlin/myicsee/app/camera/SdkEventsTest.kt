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

class SdkEventsTest {
    private val now = AlarmHistory.AGE * 2
    private val item = AlarmEvent(0, AlarmKind.HUMAN, true, now)

    @Test
    fun combinesChannelTypeAndReviewWithoutMarkingEvents() {
        val events = listOf(
            item.copy(channel = 1),
            item.copy(kind = AlarmKind.MOTION),
            item.copy(reviewed = true),
            item,
        )
        val selected = SdkEventFilter(AlarmKind.HUMAN, channel = 0, newOnly = true).select(events, now)
        assertEquals(listOf(item), selected)
        assertFalse(events.last().reviewed)
        assertEquals(events, SdkEventFilter().select(events, now))
    }

    @Test
    fun unknownChannelIsDistinctFromZeroAndAll() {
        val unassigned = item.copy(channel = null, active = false)
        val events = listOf(item, unassigned)
        assertEquals(listOf(unassigned), SdkEventFilter(channel = -1).select(events, now))
        assertEquals(listOf(item), SdkEventFilter(channel = 0).select(events, now))
        assertEquals(events, SdkEventFilter(channel = null).select(events, now))
    }

    @Test
    fun rechecksSevenDayCutoffAndValidChannelOnEverySelection() {
        val oldest = item.copy(receivedAtMs = now - AlarmHistory.AGE)
        val events = listOf(
            oldest,
            oldest.copy(receivedAtMs = oldest.receivedAtMs - 1),
            item.copy(receivedAtMs = now + 1),
            item.copy(channel = 64),
            item,
        )
        assertEquals(listOf(item, oldest), SdkEventFilter().select(events, now))
        assertEquals(emptyList(), SdkEventFilter().select(events, now + AlarmHistory.AGE + 2))
    }

    @Test
    fun returnsMostRecentEventsWithinHistoryLimit() {
        val events = (0..AlarmHistory.LIMIT).map { item.copy(receivedAtMs = now - it) }
        assertEquals(events.dropLast(1), SdkEventFilter().select(events.reversed(), now))
    }

    @Test
    fun onlyEventsOnTheCurrentChannelCanSearchItsSdCard() {
        val utc = ZoneOffset.UTC
        assertNull(sdkArchiveMinute(item.copy(channel = null), 0, now, utc))
        assertNull(sdkArchiveMinute(item, 1, now, utc))
        assertNull(sdkArchiveMinute(item.copy(channel = -1), -1, now, utc))
        assertNull(sdkArchiveMinute(item.copy(channel = 64), 64, now, utc))
        assertEquals(
            LocalDateTime.ofInstant(Instant.ofEpochMilli(now), utc),
            sdkArchiveMinute(item.copy(channel = 63), 63, now, utc),
        )
    }

    @Test
    fun rechecksTheRetentionWindowBeforeArchiveNavigation() {
        val utc = ZoneOffset.UTC
        assertNull(sdkArchiveMinute(item, 0, now + AlarmHistory.AGE + 1, utc))
        assertNull(sdkArchiveMinute(item, 0, now - 1, utc))
        assertNull(sdkArchiveMinute(item.copy(receivedAtMs = -1), 0, 0, utc))
        assertNull(sdkArchiveMinute(item.copy(receivedAtMs = Long.MAX_VALUE), 0, Long.MAX_VALUE, utc))
    }

    @Test
    fun searchStaysInTheEventHourAtMidnightAndUsesPhoneZoneOnlyOnce() {
        val received = Instant.parse("2026-12-31T21:00:02.880Z").toEpochMilli()
        val event = item.copy(receivedAtMs = received)
        assertEquals(
            LocalDateTime.of(2027, 1, 1, 0, 0),
            sdkArchiveMinute(event, 0, received, ZoneId.of("Europe/Moscow")),
        )
        assertEquals(
            LocalDateTime.of(2026, 12, 31, 21, 0),
            sdkArchiveMinute(event, 0, received, ZoneOffset.UTC),
        )
    }

    @Test
    fun oneHourSearchDoesNotJumpToAnHourBeforeTheSpringTransition() {
        val received = Instant.parse("2026-03-29T01:00:04.873Z").toEpochMilli()
        assertEquals(
            LocalDateTime.of(2026, 3, 29, 3, 0),
            sdkArchiveMinute(item.copy(receivedAtMs = received), 0, received, ZoneId.of("Europe/Berlin")),
        )
    }
}
