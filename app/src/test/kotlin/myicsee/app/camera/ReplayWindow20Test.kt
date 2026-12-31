package myicsee.app.camera

import org.junit.Assert.*
import org.junit.Test

class ReplayWindow20Test {
    private val window = ReplayWindow()
    private fun frame(ms: Int, key: Boolean = false, audio: Boolean = false, size: Int = 1) =
        ReplayUnit(ByteArray(size), ms * 1_000L, key, audio)

    @Test fun avcSkipsParameterSets() {
        assertTrue(isRandomAccess(byteArrayOf(0,0,0,1,103,7,0,0,1,104,4,0,0,1,101), false))
        assertFalse(isRandomAccess(byteArrayOf(0,0,1,65,0,0,1,101), false))
    }

    @Test fun hevcRequiresIntraPicture() {
        assertTrue(isRandomAccess(byteArrayOf(0,0,1,64,1,0,0,0,1,38,1), true))
        assertFalse(isRandomAccess(byteArrayOf(0,0,1,2,1), true))
        assertFalse(isRandomAccess(byteArrayOf(0,0,0,1), true))
        assertFalse(isRandomAccess(byteArrayOf(), true))
    }

    @Test fun cannotSaveWithoutFirstSyncFrame() {
        listOf(frame(0),frame(100),frame(200,audio=true),frame(300,true)).forEach { window.add(it, 10) }
        assertTrue(window.snapshot().isEmpty())
    }

    @Test fun wholeGroupsAndSoundAreEvictedAtWindowBoundary() {
        for (i in 0..11) {
            window.add(frame(i*1000,i%3==0),10)
            window.add(frame(i*1000+5,audio=true),10)
        }
        assertEquals(8,window.duration)
        val data = window.snapshot()
        assertTrue(data.first().key)
        assertEquals(3_000_000L,data.first().us)
        assertEquals(11_000_000L,data.last().us)
        assertEquals(8,data.count { it.sound })
    }

    @Test fun limitIsAbsoluteEvenForLongKeyIntervals() {
        val tiny = ReplayWindow(3)
        tiny.add(frame(0,true,size=3),30)
        tiny.add(frame(20),30)
        tiny.add(frame(40),30)
        assertTrue(tiny.snapshot().isEmpty())
        tiny.add(frame(60,true),30)
        tiny.add(frame(80),30)
        assertEquals(2,tiny.snapshot().size)
    }

    @Test fun replacingAudioKeepsVideoAndReleasesBytes() {
        val tiny = ReplayWindow(4)
        tiny.add(frame(0,true),10)
        tiny.add(frame(10,audio=true,size=3),10)
        tiny.clearAudio()
        tiny.add(frame(20,size=3),10)
        assertEquals(2,tiny.snapshot().size)
        assertTrue(tiny.snapshot().none { it.sound })
    }

    @Test fun independentAudioTimestampsCanInterleaveVideo() {
        listOf(frame(900,audio=true),frame(1000,true),frame(1500),frame(1200,audio=true),
            frame(1200,audio=true),frame(1700,audio=true)).forEach { window.add(it,30) }
        assertEquals(listOf(1_000_000L,1_200_000L,1_500_000L),window.snapshot().map { it.us })
    }

    @Test fun audioAtBothClipBoundariesFollowsVideoAndFutureAudioRemainsBuffered() {
        val frames = listOf(frame(0, true), frame(50), frame(100))
        val sound = listOf(frame(0, audio = true), frame(75, audio = true),
            frame(100, audio = true), frame(120, audio = true))
        (frames + sound).forEach { window.add(it, 10) }
        val first = window.snapshot()
        assertEquals(listOf(frames[0], sound[0], frames[1], sound[1], frames[2], sound[2]), first)
        assertEquals(frames, window.snapshot(includeAudio = false))
        val next = frame(150)
        window.add(next, 10)
        assertEquals(first + sound[3] + next, window.snapshot())
    }

    @Test fun longMixedWindowMatchesStableTimestampOrderingWithoutDuplicatingAudio() {
        val frames = List(750) { frame(it * 40, key = it % 50 == 0) }
        val sound = List(1_100) { frame(it * 23, audio = true) }
        (frames + sound).forEach { window.add(it, 30) }
        assertEquals((frames + sound).sortedBy { it.us }, window.snapshot())
        assertEquals(frames, window.snapshot(includeAudio = false))
    }

    @Test fun clockRollbackDropsDependentFrames() {
        listOf(frame(800,true),frame(900),frame(100),frame(200)).forEach { window.add(it,10) }
        assertTrue(window.snapshot().isEmpty())
    }

    @Test fun streamGapCannotProduceStaleReplay() {
        listOf(frame(0,true),frame(100),frame(4000),frame(4100)).forEach { window.add(it,10) }
        assertTrue(window.snapshot().isEmpty())
    }

    @Test fun clearLeavesSnapshotStableButDropsAllBufferedData() {
        listOf(frame(20,true),frame(60)).forEach { window.add(it,10) }
        val copy = window.snapshot()
        window.clear()
        assertEquals(2,copy.size)
        assertEquals(0,window.duration)
        assertTrue(window.snapshot().isEmpty())
    }
}
