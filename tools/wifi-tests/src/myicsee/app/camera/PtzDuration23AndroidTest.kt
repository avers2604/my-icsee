package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import java.util.concurrent.TimeUnit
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PtzDuration23AndroidTest {
    private val context = RuntimeEnvironment.getApplication()
    private val sent = mutableListOf<String>()
    private val keys = mutableListOf<Button>()
    private val touch = PtzTouch(object : PtzTouch.Motor {
        override fun start(direction: Direction) = sent.add(direction.name)
        override fun release() { sent.add("release") }
        override fun stop() { sent.add("stop") }
    })
    private val clock = shadowOf(Looper.getMainLooper())

    private fun press() {
        val event = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 1f, 1f, 0)
        try {
            keys.first().dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    @Test
    fun eachLimitReleasesExactlyOnceAndRequiresANewPress() {
        touch.install(LinearLayout(context), keys)
        touch.shortHold = true
        for (limit in PtzDuration.entries) {
            sent.clear()
            touch.duration = limit
            press()
            clock.idleFor(limit.ms - 1L, TimeUnit.MILLISECONDS)
            assertEquals(listOf("UP"), sent)
            clock.idleFor(1L, TimeUnit.MILLISECONDS)
            assertEquals(listOf("UP", "release"), sent)
            clock.idleFor(500L, TimeUnit.MILLISECONDS)
            assertEquals(2, sent.size)
        }
        touch.dispose()
    }

    @Test
    fun changingLimitDoesNotExtendAMovingGesture() {
        touch.install(LinearLayout(context), keys)
        touch.shortHold = true
        press()
        touch.duration = PtzDuration.LONGER
        assertEquals(listOf("UP", "release"), sent)
        clock.idleFor(500L, TimeUnit.MILLISECONDS)
        assertEquals(2, sent.size)
        touch.dispose()
    }

    @Test
    fun localChoiceRestoresPerMotorAndFallsBackForLegacyOrCorruptPreferences() {
        val owner = Robolectric.buildActivity(Activity::class.java).setup()
        val host = owner.get()
        val id = CameraProfile.newId()
        val prefs = PtzCalibration(host, id)
        try {
            val row = PtzShortRow(host)
            lateinit var dialog: AlertDialog
            prefs.remember("short:A", "1")
            row.bind(prefs, "A", touch) { dialog = it }
            assertEquals(PtzDuration.STANDARD, touch.duration)
            assertTrue(touch.shortHold)
            row.duration.performClick()
            val list = checkNotNull(dialog.listView)
            list.performItemClick(checkNotNull(list.adapter).getView(0, null, list), 0, 0L)
            assertEquals(PtzDuration.FINE, touch.duration)
            prefs.remember("duration:B", "99999")
            row.bind(prefs, "B", touch) { dialog = it }
            assertFalse(touch.shortHold)
            assertEquals(View.GONE, row.duration.visibility)
            assertEquals(PtzDuration.STANDARD, touch.duration)
            row.bind(prefs, "A", touch) { dialog = it }
            assertEquals(PtzDuration.FINE, touch.duration)
            assertEquals(View.VISIBLE, row.duration.visibility)
            assertTrue(sent.isEmpty())
        } finally {
            PtzCalibration.forget(host, id)
            owner.pause().stop().destroy()
        }
    }
}
