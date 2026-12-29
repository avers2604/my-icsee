package myicsee.app.camera

import myicsee.core.PlaybackAdmission
import myicsee.core.PlaybackKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraWallPolicyTest {
    private val first = SavedCamera("a", "Hall", "192.168.10.1", true)
    private val alias = SavedCamera("alias", "Hall SD", first.host, false)
    private val second = SavedCamera("b", "Entry", "192.168.10.2", false)
    private val third = SavedCamera("c", "Kitchen", "192.168.10.3", false)

    @Test
    fun distinctCamerasDoNotCountSecondLensOrDuplicatedHost() {
        val missing = SavedCamera("unknown", null, null, false)
        val choices = wallChoices(listOf(missing, first, first, alias))
        assertEquals(3, choices.size)
        assertTrue(wallPair(choices).isEmpty())
        val pair = wallPair(choices + wallChoices(listOf(second)))
        assertEquals(listOf(WallSource(first, 0), WallSource(second, 0)), pair)
        assertTrue(WallSource(first, 1).distinctFrom(pair[1]))
    }

    @Test
    fun sharedGateReleasesOnlyAfterBothStop() {
        val gate = PlaybackAdmission()
        val group = WallAdmission(gate)
        val a = checkNotNull(group.enter(WallSource(first, 1)))
        assertNull(group.enter(WallSource(first, 0)))
        assertNull(group.enter(WallSource(alias, 0)))
        val b = checkNotNull(group.enter(WallSource(second, 0)))
        assertNull(group.enter(WallSource(third, 0)))
        assertNull(gate.tryAcquire(PlaybackKind.CARD))
        a.close()
        assertEquals(PlaybackKind.FULLSCREEN, gate.current())
        val replacement = checkNotNull(group.enter(WallSource(third, 0)))
        a.close()
        b.close()
        assertNull(gate.tryAcquire(PlaybackKind.ARCHIVE))
        replacement.close()
        assertNull(gate.current())
    }

    @Test
    fun wallDoesNotStealAnotherPlayersLease() {
        val gate = PlaybackAdmission()
        val group = WallAdmission(gate)
        val lease = checkNotNull(gate.tryAcquire(PlaybackKind.FULLSCREEN))
        assertNull(group.enter(WallSource(first, 0)))
        lease.close()
        checkNotNull(group.enter(WallSource(first, 0))).close()
        assertNull(gate.current())
    }

    @Test
    fun liveCardCanExtendOnceWithoutReopeningAfterExpiry() {
        val preview = CardLiveWindow(500)
        assertEquals(30, preview.secondsLeft(500))
        assertEquals(1, preview.secondsLeft(30_499))
        assertEquals(30_001L, preview.extend(30_499))
        assertNull(preview.extend(30_500))
        assertEquals(30, preview.secondsLeft(30_500))
        assertEquals(0, preview.secondsLeft(60_500))
        assertNull(CardLiveWindow(500).extend(30_500))
    }
}
