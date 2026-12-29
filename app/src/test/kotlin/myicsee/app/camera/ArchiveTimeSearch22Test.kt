package myicsee.app.camera

import myicsee.core.ArchiveCue
import org.junit.Test
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ArchiveTimeSearch22Test {
    @Test
    fun acceptsClockAndDigitsIncludingMidnightAndEndOfDay() {
        assertEquals(0, ArchiveTimeSearch.parse("0000"))
        assertEquals(33_300, ArchiveTimeSearch.parse("9:15"))
        assertEquals(33_300, ArchiveTimeSearch.parse("0915"))
        assertEquals(33_301, ArchiveTimeSearch.parse(" 09:15:01 "))
        assertEquals(33_301, ArchiveTimeSearch.parse("091501"))
        assertEquals(86_399, ArchiveTimeSearch.parse("235959"))
    }

    @Test
    fun invalidTimesAreNeverSilentlyClamped() {
        listOf("", "24:00", "12:60", "16:07:60", "7:1", "915", "10:3001", "10::03", "19:28:00x", "-100").forEach {
            assertNull(ArchiveTimeSearch.parse(it), it)
        }
        assertFailsWith<IllegalArgumentException> { ArchiveTimeSearch.locate(86_400, emptyList()) }
    }

    @Test
    fun overlapKeepsTheOriginalIndicesAndRespectsExclusiveEnds() {
        val ranges = listOf(20 to 30, 0 to 0, 10 to 21, 21 to 25)
        assertEquals(listOf(ArchiveCue.Jump(20, listOf(0, 2))), ArchiveTimeSearch.locate(20, ranges))
        assertEquals(listOf(ArchiveCue.Jump(21, listOf(0, 3))), ArchiveTimeSearch.locate(21, ranges))
    }

    @Test
    fun gapOffersBothSidesWithAllOverlappingClipsRegardlessOfCatalogOrder() {
        val ranges = listOf(55 to 60, 10 to 20, 1 to 5, 28 to 39, 15 to 20)
        val expected = listOf(ArchiveCue.Jump(19, listOf(1, 4)), ArchiveCue.Jump(28, listOf(3)))
        assertEquals(expected, ArchiveTimeSearch.locate(20, ranges))
        assertEquals(expected, ArchiveTimeSearch.locate(27, ranges))
    }

    @Test
    fun noCrossDayGuessOrSyntheticRecordingForEmptyAndMalformedRanges() {
        val ranges = listOf(2 to 7, 0 to 0, -1 to 4, 444 to 86_401)
        assertEquals(listOf(ArchiveCue.Jump(2, listOf(0))), ArchiveTimeSearch.locate(0, ranges))
        assertEquals(listOf(ArchiveCue.Jump(6, listOf(0))), ArchiveTimeSearch.locate(86_399, ranges))
        assertEquals(emptyList(), ArchiveTimeSearch.locate(3600, emptyList()))
    }

    @Test
    fun minuteCorrectionCarriesAcrossMidnightAndRespectsLimits() {
        val start = LocalDateTime.of(2026, 12, 31, 23, 59, 55)
        val cue = ArchiveCue(start)
        assertEquals(LocalDateTime.of(2027, 1, 1, 0, 0, 55), cue.corrected(60)?.start)
        assertEquals(start.minusSeconds(60), cue.corrected(-60)?.start)
        assertEquals(start, cue.corrected(0)?.start)
        assertNull(cue.corrected(86_460))
    }
}
