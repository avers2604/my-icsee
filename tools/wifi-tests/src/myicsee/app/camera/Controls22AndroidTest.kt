package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.os.Looper
import android.view.MotionEvent
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.TimeUnit
import myicsee.app.R
import myicsee.app.camera.OnvifMediaCodec.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Controls22AndroidTest {
    private val context = RuntimeEnvironment.getApplication()
    private val events = mutableListOf<String>()
    private val buttons = mutableListOf<Button>()
    private val touch = PtzTouch(object : PtzTouch.Motor {
        override fun start(direction: Direction) = events.add(direction.name)
        override fun release() { events.add("release") }
        override fun stop() { events.add("stop") }
    })
    private val video = FrameLayout(context)

    init {
        touch.install(LinearLayout(context), buttons)
        video.layout(0, 0, 640, 480)
        touch.attachVideo(video)
    }

    private fun gesture(action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(0, 0, action, x, y, 0)
        try {
            video.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    @Test
    fun shortSwipeReleasesOnTimeoutAndNeverRepeatsUnderHeldFinger() {
        touch.shortHold = true
        gesture(MotionEvent.ACTION_DOWN, 300f, 240f)
        gesture(MotionEvent.ACTION_MOVE, 440f, 240f)
        assertEquals(listOf("RIGHT"), events)
        shadowOf(Looper.getMainLooper()).idleFor(PtzPulse.TAP_MS.toLong(), TimeUnit.MILLISECONDS)
        gesture(MotionEvent.ACTION_MOVE, 300f, 100f)
        touch.stopped(true)
        gesture(MotionEvent.ACTION_UP, 300f, 100f)
        assertEquals(listOf("RIGHT", "release"), events)
        touch.dispose()
    }

    @Test
    fun shortSwipeChangingDirectionReleasesImmediatelyWithoutSchedulingAnotherMove() {
        touch.shortHold = true
        gesture(MotionEvent.ACTION_DOWN, 300f, 240f)
        gesture(MotionEvent.ACTION_MOVE, 440f, 240f)
        gesture(MotionEvent.ACTION_MOVE, 300f, 100f)
        touch.stopped(true)
        gesture(MotionEvent.ACTION_UP, 300f, 100f)
        assertEquals(listOf("RIGHT", "release"), events)
        touch.dispose()
    }

    @Test
    fun settingIsLocalToOneMotorAndCameraWithNoNetworkAction() {
        val id = CameraProfile.newId()
        val settings = PtzCalibration(context, id)
        val button = Button(context)
        button.bindShortHold(settings, "first", touch)
        assertFalse(touch.shortHold)
        button.performClick()
        assertTrue(touch.shortHold)
        button.bindShortHold(settings, "second", touch)
        assertFalse(touch.shortHold)
        button.bindShortHold(PtzCalibration(context, CameraProfile.newId()), "first", touch)
        assertFalse(touch.shortHold)
        button.bindShortHold(settings, "first", touch)
        assertTrue(touch.shortHold)
        PtzCalibration.forget(context, id)
        button.bindShortHold(settings, "first", touch)
        assertFalse(touch.shortHold)
        assertTrue(events.isEmpty())
        touch.dispose()
    }

    @Test
    fun ambiguousLightHasAReadOnlyExplanationAndNoWriteButton() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val host = controller.get()
        val camera = checkNotNull(CameraProfile.of(CameraProfile.newId(), "Test", "rtsp://192.168.8.23:554/1", "", ""))
        try {
            DvripLightingDialog(host, camera).use { dialog ->
                val data = DvripLightSession.Result(DvripLightingStatus.from(null, null), ambiguous = true)
                DvripLightingDialog::class.java.getDeclaredMethod("finishLight", DvripLightSession.Result::class.java)
                    .apply { isAccessible = true }.invoke(dialog, data)
                val screen = ShadowDialog.getLatestDialog() as AlertDialog
                val message = checkNotNull(screen.findViewById<TextView>(android.R.id.message))
                assertTrue(message.text.contains(host.getString(R.string.session_light_channels)))
                assertEquals(host.getString(android.R.string.ok), screen.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
                assertEquals(host.getString(R.string.light22_details), screen.getButton(AlertDialog.BUTTON_NEUTRAL).text.toString())
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
