package myicsee.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameRegionTest {
    @Test
    fun unknownPreferencesNeverForceSplitting() {
        assertEquals(FrameRegion.FULL, FrameRegion.restore(null))
        assertEquals(FrameRegion.FULL, FrameRegion.restore("second"))
        assertEquals(FrameRegion.FULL, FrameRegion.FULL.half(true))
        assertFalse(FrameRegion.FULL.split)
        FrameRegion.entries.forEach { assertEquals(it, FrameRegion.restore(it.name)) }
    }

    @Test
    fun stackedSourceFillsEachViewportWithOneHalf() {
        val aspect = 1920.0 / 2160
        val top = FrameRegion.STACK.half(false)
        val bottom = FrameRegion.STACK.half(true)
        assertEquals(FrameRegion.TOP, top)
        assertEquals(FrameRegion.BOTTOM, bottom)
        assertEquals(1920.0 / 1080, top.aspect(aspect), 0.0001)
        assertEquals(0f, top.translateY(540), 0f)
        assertEquals(-540f, bottom.translateY(540), 0f)
        assertEquals(0f, bottom.translateX(960), 0f)
        assertEquals(FrameRegion.STACK, bottom.both())
        assertFalse(bottom.both().cropped)
        assertTrue(bottom.both().split)
    }

    @Test
    fun sideBySideSourceUsesHorizontalOffsetOnly() {
        val aspect = 3840.0 / 1080
        val left = FrameRegion.PAIR.half(false)
        val right = FrameRegion.PAIR.half(true)
        assertEquals(FrameRegion.LEFT, left)
        assertEquals(FrameRegion.RIGHT, right)
        assertEquals(1920.0 / 1080, right.aspect(aspect), 0.0001)
        assertEquals(0f, left.translateX(960), 0f)
        assertEquals(-960f, right.translateX(960), 0f)
        assertEquals(0f, right.translateY(540), 0f)
        assertEquals(FrameRegion.PAIR, left.both())
        assertEquals(aspect, left.both().aspect(aspect), 0.0001)
        assertEquals(aspect, FrameRegion.FULL.aspect(aspect), 0.0001)
    }
}
