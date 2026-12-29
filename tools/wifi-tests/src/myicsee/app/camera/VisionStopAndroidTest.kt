package myicsee.app.camera

import android.app.Activity
import android.view.View
import android.widget.Button
import myicsee.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class VisionStopAndroidTest {
    @Test
    fun sharedHeaderSurvivesLateCleanupAndNeverPlacesAButtonOnTheVideo() {
        val controller = Robolectric.buildActivity(Activity::class.java).create()
        try {
            val host = controller.get()
            val header = Button(host).apply { visibility = View.GONE }
            val first = CameraVideoFrame(host).apply { visionStop = header }
            val second = CameraVideoFrame(host).apply { visionStop = header }
            val before = first.childCount
            val old = VisionStop(first)
            old.show { error("Old session") }
            assertEquals(before, first.childCount)
            assertEquals(View.VISIBLE, header.visibility)
            assertEquals(host.getString(R.string.vision_loading), header.tooltipText)
            assertTrue(header.text.isEmpty())
            var taps = 0
            val active = VisionStop(second)
            active.show { taps++ }
            active.describe(R.string.vision_patrol_stop)
            old.describe(R.string.vision_stop)
            old.close()
            assertEquals(View.VISIBLE, header.visibility)
            assertEquals(host.getString(R.string.vision_patrol_stop), header.contentDescription)
            assertEquals(header.tooltipText, header.contentDescription)
            assertTrue(header.performClick())
            assertEquals(1, taps)
            active.close()
            assertEquals(View.GONE, header.visibility)
            assertNull(header.tooltipText)
            assertNull(header.contentDescription)
            assertFalse(header.hasOnClickListeners())
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun standaloneFrameStillOffersAVisibleStopButton() {
        val controller = Robolectric.buildActivity(Activity::class.java).create()
        try {
            val frame = CameraVideoFrame(controller.get())
            val before = frame.childCount
            val stop = VisionStop(frame)
            stop.show { stop.close() }
            stop.describe(R.string.vision_stop)
            val button = frame.getChildAt(before) as Button
            assertEquals(frame.context.getString(R.string.vision_stop), button.text.toString())
            assertTrue(button.performClick())
            assertEquals(before, frame.childCount)
        } finally {
            controller.destroy()
        }
    }
}
