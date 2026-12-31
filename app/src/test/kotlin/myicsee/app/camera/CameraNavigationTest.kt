package myicsee.app.camera

import kotlin.test.Test
import kotlin.test.assertEquals

class CameraNavigationTest {
    @Test fun rejectsEdgeBackSlantedSlowAndShortGestures() {
        fun swipe(x: Float = 200f, dx: Float = -145f, dy: Float = 2f, ms: Long = 350L) =
            swipeCamera(x, dx, dy, 400f, 1f, ms)
        assertEquals(1, swipe())
        assertEquals(-1, swipe(dx = 150f))
        assertEquals(0, swipe(x = 10f))
        assertEquals(0, swipe(x = 390f))
        assertEquals(0, swipe(dx = 50f))
        assertEquals(0, swipe(dy = 120f))
        assertEquals(0, swipe(ms = 1500L))
        assertEquals(0, swipe(dx = Float.NaN))
    }
}
