package myicsee.app.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PtzDragTest {
    @Test fun splitFramesHaveNoOverlapAndDeadZonesDoNotAcceptTouches() {
        for (x in 0..10) for (y in 0..8) {
            fun inside(zone: PtzRegion) = zone.contains(x.toFloat(), y.toFloat(), 11, 9)
            assertTrue(inside(PtzRegion.FULL))
            assertTrue(inside(PtzRegion.TOP) xor inside(PtzRegion.BOTTOM))
            assertTrue(inside(PtzRegion.LEFT) xor inside(PtzRegion.RIGHT))
            assertFalse(inside(PtzRegion.OFF))
        }
        for (region in PtzRegion.entries) {
            assertFalse(region.contains(0f, 4f, 8, 4))
            assertFalse(region.contains(-1f, 1f, 8, 4))
            assertFalse(region.contains(Float.NaN, 0f, 8, 4))
            assertFalse(region.contains(0f, 0f, 0, 0))
        }
        assertFalse(PtzRegion.TOP.contains(1f, 2f, 8, 4))
        assertTrue(PtzRegion.BOTTOM.contains(1f, 2f, 8, 4))
        assertTrue(PtzRegion.RIGHT.contains(4f, 1f, 8, 4))
    }

    @Test fun rateCannotExceedTheChosenLimit() {
        for (limit in 1..8) {
            assertEquals(1, PtzDrag.rate(25f, limit, 0))
            assertEquals(limit, PtzDrag.rate(100f, limit, 0))
            for (prev in 0..8) for (dp in 20..120) {
                assertTrue(PtzDrag.rate(dp.toFloat(), limit, prev) in 1..limit)
            }
        }
        assertEquals(2, PtzDrag.rate(58f, 2, 1))
    }

    @Test fun smallMovementsNearTheBoundaryKeepVelocity() {
        var rate = 0
        val rates = listOf(26, 53, 50, 90, 85, 79, 45, 43).map {
            rate = PtzDrag.rate(it.toFloat(), 8, rate)
            rate
        }
        assertEquals(listOf(1, 4, 4, 8, 8, 4, 4, 1), rates)
    }
}
