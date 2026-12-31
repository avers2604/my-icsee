package myicsee.app.camera

import android.app.Activity
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import myicsee.app.camera.OnvifMediaCodec.Direction
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
@LooperMode(LooperMode.Mode.PAUSED)
class PtzDragAndroidTest {
    private val calls = mutableListOf<String>()
    private lateinit var touch: PtzTouch
    private lateinit var frame: View
    private var cue = false
    private val motor = object : PtzTouch.VariableMotor {
        override val speedLimit = 8
        override fun start(direction: Direction) = start(direction, speedLimit)
        override fun start(direction: Direction, rate: Int) = calls.add("$direction:$rate")
        override fun release() { calls.add("stop") }
        override fun stop() { calls.add("halt") }
    }

    @Before fun init() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        frame = object : View(activity), PtzTouch.SwipeSurface {
            override fun accepts(x: Float, y: Float) = y < 120f * resources.displayMetrics.density
            override fun cue(x: Float, y: Float, endX: Float, endY: Float) {
                this@PtzDragAndroidTest.cue = true
            }
            override fun resetCue() { this@PtzDragAndroidTest.cue = false }
        }
        touch = PtzTouch(motor)
        touch.install(LinearLayout(activity), mutableListOf())
        touch.attachVideo(frame)
    }

    @After fun close() { touch.dispose() }

    private fun send(action: Int, x: Int, y: Int = 40) {
        val scale = frame.resources.displayMetrics.density
        val event = MotionEvent.obtain(0L, 0L, action, x * scale, y * scale, 0)
        try {
            touch.onTouch(frame, event)
        } finally {
            event.recycle()
        }
    }

    @Test fun coalescesSpeedChangesAndCancelsPendingMovement() {
        send(MotionEvent.ACTION_DOWN, 10)
        send(MotionEvent.ACTION_MOVE, 40)
        send(MotionEvent.ACTION_MOVE, 64)
        send(MotionEvent.ACTION_MOVE, 108)
        assertEquals(listOf("RIGHT:1", "stop"), calls)
        touch.stopped(true)
        send(MotionEvent.ACTION_MOVE, 94)
        send(MotionEvent.ACTION_MOVE, 60)
        send(MotionEvent.ACTION_UP, 60)
        touch.stopped(true)
        assertEquals(listOf("RIGHT:1", "stop", "RIGHT:8", "stop"), calls)
        assertFalse(cue)
    }

    @Test fun crossingTheChosenLensBoundaryStopsWithoutReactivation() {
        send(MotionEvent.ACTION_DOWN, 10, 170)
        send(MotionEvent.ACTION_MOVE, 110)
        send(MotionEvent.ACTION_UP, 110)
        send(MotionEvent.ACTION_DOWN, 10)
        send(MotionEvent.ACTION_MOVE, 40)
        send(MotionEvent.ACTION_MOVE, 48, 121)
        touch.stopped(true)
        send(MotionEvent.ACTION_MOVE, 40)
        assertEquals(listOf("RIGHT:1", "stop"), calls)
        assertFalse(cue)
    }

    @Test fun rejectedStopCannotRestartAndTimeoutClearsTheOverlay() {
        send(MotionEvent.ACTION_DOWN, 10)
        send(MotionEvent.ACTION_MOVE, 70)
        send(MotionEvent.ACTION_MOVE, 110)
        touch.stopped(false)
        send(MotionEvent.ACTION_MOVE, 110)
        assertFalse(cue)
        send(MotionEvent.ACTION_UP, 110)
        send(MotionEvent.ACTION_DOWN, 10)
        send(MotionEvent.ACTION_MOVE, 110)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4))
        assertEquals(listOf("RIGHT:4", "stop", "RIGHT:8", "stop"), calls)
        assertFalse(cue)
    }

    @Test fun shortHoldSendsOnlyOneCommand() {
        touch.shortHold = true
        send(MotionEvent.ACTION_DOWN, 10)
        send(MotionEvent.ACTION_MOVE, 40)
        send(MotionEvent.ACTION_MOVE, 110)
        send(MotionEvent.ACTION_CANCEL, 110)
        touch.stopped(true)
        assertEquals(listOf("RIGHT:8", "stop"), calls)
        assertFalse(cue)
    }
}
