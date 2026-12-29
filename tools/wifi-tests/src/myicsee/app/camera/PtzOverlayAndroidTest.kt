package myicsee.app.camera

import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import myicsee.app.camera.OnvifMediaCodec.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A fake motor and two distinct frames exercise the actual Android touch dispatch. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35], qualifiers = "ru-rRU-w320dp-h640dp-normal-long-night-xhdpi")
class PtzOverlayAndroidTest {
    private val context = RuntimeEnvironment.getApplication()
    private val events = mutableListOf<String>()
    private val stream = TextView(context)
    private val overlay = PtzOverlay(context, stream)
    private val first = FrameLayout(context)
    private val second = FrameLayout(context)
    private val panel = LinearLayout(context)
    private val keys = mutableListOf<Button>()
    private var continuous = true
    private val touch =
        PtzTouch(
            object : PtzTouch.Motor {
                override fun start(direction: Direction): Boolean = events.add(direction.name)

                override fun release() {
                    events.add("release")
                }

                override fun stop() {
                    events.add("stop")
                }

                override fun continuous() = continuous
            },
        )
    private val stop = touch.install(panel, keys)
    private val ring = stop.parent as FrameLayout

    private fun bind() {
        first.layout(0, 0, 640, 480)
        second.layout(0, 0, 640, 480)
        touch.attachVideo(second)
        overlay.selectLens(2)
        overlay.bind(touch, stop, "XM")
    }

    private fun point(
        view: View,
        action: Int,
        x: Int = 20,
        y: Int = 20,
    ): Boolean {
        val event = MotionEvent.obtain(0, 10, action, x.toFloat(), y.toFloat(), 0)
        return try {
            view.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    @Test
    fun movesOnlyTheDialAndStopsAcrossBothTransitions() {
        bind()
        point(keys.first(), MotionEvent.ACTION_DOWN)
        overlay.focus(true)
        assertSame(overlay.stage, ring.parent)
        assertSame(second, touch.surface)
        assertTrue(overlay.badge.text.contains("2"))
        assertTrue(overlay.toggle.isSelected)
        assertEquals(View.GONE, stream.visibility)
        assertFalse(point(first, MotionEvent.ACTION_DOWN))
        assertTrue(point(second, MotionEvent.ACTION_DOWN, 300, 240))
        assertTrue(point(second, MotionEvent.ACTION_MOVE, 440, 240))
        overlay.focus(false)
        assertSame(panel, ring.parent)
        assertSame(second, touch.surface)
        assertEquals(View.VISIBLE, stream.visibility)
        assertEquals(listOf("UP", "release", "RIGHT", "release"), events)
    }

    @Test
    fun hidingCancelsPendingTurnAndReusesSameStopKey() {
        overlay.focus(true)
        bind()
        assertTrue(point(second, MotionEvent.ACTION_DOWN, 300, 240))
        point(second, MotionEvent.ACTION_MOVE, 440, 240)
        point(second, MotionEvent.ACTION_MOVE, 300, 120)
        assertTrue(overlay.toggle())
        assertNull(touch.surface)
        touch.stopped(true)
        assertFalse(point(second, MotionEvent.ACTION_DOWN))
        assertTrue(overlay.toggle())
        assertSame(second, touch.surface)
        point(keys.first(), MotionEvent.ACTION_DOWN)
        point(stop, MotionEvent.ACTION_DOWN)
        point(keys.first(), MotionEvent.ACTION_UP)
        overlay.clear()
        touch.dispose()
        assertNull(touch.surface)
        assertSame(panel, ring.parent)
        assertEquals(listOf("RIGHT", "release", "UP", "release"), events)
    }

    @Test
    fun relativeModeNeverArmsSwipesOrOpensFloatingControls() {
        continuous = false
        bind()
        overlay.focus(true)
        assertFalse(overlay.toggle())
        assertSame(panel, ring.parent)
        assertFalse(point(second, MotionEvent.ACTION_DOWN))
        assertTrue(events.isEmpty())
    }

    @Test
    fun compactDialKeepsAccessibleKeysAndCancelsOnRelocation() {
        bind()
        overlay.focus(true)
        val stage = overlay.stage
        stage.measure(
            View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(960, View.MeasureSpec.EXACTLY),
        )
        stage.layout(0, 0, 640, 960)
        keys.forEach { key ->
            assertTrue(key.width >= LiveLayout.dp(context, 48))
            assertTrue(key.height >= LiveLayout.dp(context, 48))
        }
        point(keys.first(), MotionEvent.ACTION_DOWN)
        stage.getChildAt(0).performClick()
        point(keys.first(), MotionEvent.ACTION_MOVE)
        point(keys.first(), MotionEvent.ACTION_UP)
        assertEquals(listOf("UP", "release"), events)
        assertSame(overlay.stage, ring.parent)
    }

    @Test
    fun draggingHandleStopsCurrentMoveAndRepositionsWithoutSendingAnother() {
        bind()
        overlay.focus(true)
        val stage = overlay.stage
        stage.measure(
            View.MeasureSpec.makeMeasureSpec(960, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY),
        )
        stage.layout(0, 0, 960, 640)
        val handle = stage.getChildAt(0)
        val oldX = ring.x
        val oldY = ring.y
        point(keys.first(), MotionEvent.ACTION_DOWN)
        point(handle, MotionEvent.ACTION_DOWN, 30, 30)
        point(handle, MotionEvent.ACTION_MOVE, -450, -400)
        point(handle, MotionEvent.ACTION_UP, -450, -400)
        assertTrue(ring.x < oldX && ring.y < oldY)
        assertTrue(handle.x >= 0f && handle.y >= 0f)
        assertTrue(ring.x + ring.width <= stage.width && ring.y + ring.height <= stage.height)
        assertEquals(listOf("UP", "release"), events)
        val movedX = ring.x
        val movedY = ring.y
        overlay.focus(false)
        assertEquals(0f, ring.translationX, 0f)
        assertEquals(0f, ring.translationY, 0f)
        overlay.focus(true)
        assertEquals(movedX, ring.x, 0.1f)
        assertEquals(movedY, ring.y, 0.1f)
        assertSame(second, touch.surface)
        assertEquals(listOf("UP", "release"), events)
    }
}
