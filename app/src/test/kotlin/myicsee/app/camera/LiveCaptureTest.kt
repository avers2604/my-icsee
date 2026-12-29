package myicsee.app.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer

class LiveCaptureTest {
    @Test
    fun portraitAndLandscapeInputsAreBoundedAlignedAndNotDistortedIntoSquares() {
        assertEquals(LiveCaptureSize(960, 544), LiveCaptureSize.fit(1920, 1080, true))
        assertEquals(LiveCaptureSize(544, 960), LiveCaptureSize.fit(1080, 1920, true))
        assertEquals(LiveCaptureSize(1600, 900), LiveCaptureSize.fit(3840, 2160, false))
        assertEquals(LiveCaptureSize(639, 361), LiveCaptureSize.fit(639, 361, false))
        assertNull(LiveCaptureSize.fit(0, 600, true))
        assertNull(LiveCaptureSize.fit(900, 0, false))
        assertNull(LiveCaptureSize.fit(120, 10, true))
    }

    @Test
    fun clipClockPreservesElapsedTimeAndCapsTheFinalFrameAtOneMinute() {
        val timer = CaptureClock()
        assertEquals(0L, timer.sample(735))
        assertNull(timer.sample(735))
        assertNull(timer.sample(700))
        assertEquals(278000L, timer.sample(1013))
        assertEquals(378000L, timer.end())
        assertEquals(59900000L, timer.sample(60635))
        assertNull(timer.sample(60636))
        assertNull(timer.sample(75735))
        assertEquals(60000000L, timer.end())
    }

    @Test
    fun limitedRangeLumaAndAveragedChromaRespectPlanarRowStrides() {
        val y = ByteBuffer.allocate(8)
        val u = ByteBuffer.allocate(2)
        val v = ByteBuffer.allocate(2)
        LiveCaptureYuv(LiveCaptureSize(2, 2)).convert(
            intArrayOf(0xff0000, 0x00ff00, 0x0000ff, 0xffffff),
            CapturePlane(y, 4, 1),
            CapturePlane(u, 2, 1),
            CapturePlane(v, 2, 1),
        )
        assertArrayEquals(byteArrayOf(82, 144.toByte(), 0, 0, 41, 235.toByte(), 0, 0), y.array())
        assertArrayEquals(byteArrayOf(128.toByte(), 0), u.array())
        assertArrayEquals(byteArrayOf(128.toByte(), 0), v.array())
    }

    @Test
    fun redAndBlueStayInTheirOwnChromaPlaneWhenBuffersShareMemory() {
        val uv = ByteBuffer.allocate(7)
        val y = ByteBuffer.allocate(12)
        val red = 0xff0000
        val blue = 0x0000ff
        LiveCaptureYuv(LiveCaptureSize(4, 2)).convert(
            intArrayOf(red, red, blue, blue, red, red, blue, blue),
            CapturePlane(y.apply { position(1) }, 6, 1),
            CapturePlane(uv.duplicate().apply { position(1) }, 6, 2),
            CapturePlane(uv.duplicate().apply { position(2) }, 6, 2),
        )
        val expected = intArrayOf(0, 90, 240, 240, 110, 0, 0)
        assertArrayEquals(expected, uv.array().map { it.toInt() and 255 }.toIntArray())
        assertArrayEquals(byteArrayOf(0, 82, 82, 41, 41, 0, 0, 82, 82, 41, 41, 0), y.array())
    }
}
