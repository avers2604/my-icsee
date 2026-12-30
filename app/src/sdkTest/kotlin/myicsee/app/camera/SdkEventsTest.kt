package myicsee.app.camera

import myicsee.core.AlarmEvent
import myicsee.core.AlarmHistory
import myicsee.core.AlarmKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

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
}
