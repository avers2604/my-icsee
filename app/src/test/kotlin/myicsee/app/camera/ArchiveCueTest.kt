package myicsee.app.camera

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class ArchiveCueTest {
    @Test fun exactClockIncludingMidnightAndChannelZero() {
        assertEquals(ArchiveCue(LocalDateTime.of(1970, 1, 1, 0, 0), 0), ArchiveCue.from(0, 0, 0))
        assertEquals(ArchiveCue(LocalDateTime.of(1970, 1, 2, 23, 59, 59), 63), ArchiveCue.from(1, 86399, 63))
    }

    @Test fun missingOrInvalidDetailsCannotSelectAnotherChannel() {
        for (c in listOf(null, -1, 64)) assertNull(ArchiveCue.from(0, 5, c))
        for (t in listOf(null, -1, 86400)) assertNull(ArchiveCue.from(0, t, 0))
        for (d in listOf(-1L, Long.MAX_VALUE)) assertNull(ArchiveCue.from(d, 1, 2))
    }
}
