package myicsee.app

import myicsee.app.camera.SavedCamera
import myicsee.core.AlarmEvent
import myicsee.core.AlarmKind
import myicsee.core.AlarmPolicy
import myicsee.core.CameraAlertFilter
import myicsee.core.PersonEpisodes
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PersonEpisodesTest {
    private fun human(
        ms: Long,
        on: Boolean = true,
        ch: Int? = 0,
    ) = AlarmEvent(ch, AlarmKind.HUMAN, on, ms)

    @Test fun groupOnlyShortGapsAndDoNotInventEnd() {
        val history = listOf(human(100), human(3000, false), human(4200), human(5000, false), human(12000))
        val episodes = PersonEpisodes.summarize(history.reversed())
        assertEquals(2, episodes.size)
        assertNull(episodes.first().endMs)
        assertEquals(5000L, episodes.last().endMs)
        assertEquals(2, episodes.last().reports)
        assertEquals(100L, episodes.last().start.receivedAtMs)
    }

    @Test fun noInferenceFromMotionOrOtherChannel() {
        val history =
            listOf(
                human(100),
                human(200, false, null),
                human(300, false, 1),
                human(400, false).copy(kind = AlarmKind.MOTION),
            )
        assertNull(PersonEpisodes.summarize(history).single().endMs)
        assertTrue(PersonEpisodes.summarize(history.drop(1)).isEmpty())
    }

    @Test fun keepCamerasAndDaysSeparate() {
        val one = SavedCamera("one", "Entry", null, false)
        val two = SavedCamera("two", "Entry", null, false)
        val feed =
            EventFeed(
                listOf(FeedEntry(one, human(100)), FeedEntry(two, human(100)), FeedEntry(two, human(200, false))),
                true,
            )
        val summary = feed.episodes()
        assertTrue(summary.partial)
        assertEquals(
            2,
            summary
                .grouped(AlarmKind.HUMAN, ZoneId.of("UTC"))
                .values
                .first()
                .size,
        )
        assertNull(
            summary.entries
                .first { it.camera.id == "one" }
                .episode
                ?.endMs,
        )
        assertEquals(3, feed.entries.size)
    }

    @Test fun prioritizePersonEvenIfMotionJustAlerted() {
        val filter = CameraAlertFilter()
        val policy = AlarmPolicy.ALL
        assertTrue(filter.admit(human(0).copy(kind = AlarmKind.MOTION), policy, 0))
        assertTrue(filter.admit(human(10), policy, 10))
        assertFalse(filter.admit(human(31_000), policy, 31_000))
        assertTrue(filter.admit(human(32_000, ch = 1), policy, 32_000))
        assertFalse(filter.admit(human(33_000, false), policy, 33_000))
        assertFalse(filter.admit(human(34_000), policy, 34_000))
        assertTrue(filter.admit(human(39_000), policy, 39_000))
        assertFalse(filter.admit(human(40_000, ch = 2), AlarmPolicy.OFF, 40_000))
        assertFalse(filter.admit(human(41_000, ch = 2).copy(kind = AlarmKind.MOTION), AlarmPolicy.HUMAN_ONLY, 41_000))
    }
}
