package myicsee.app.camera

import android.view.View.MeasureSpec
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class FrameZoomAndroidTest {
    private fun frame() =
        CameraVideoFrame(RuntimeEnvironment.getApplication()).apply {
            measure(
                MeasureSpec.makeMeasureSpec(640, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(360, MeasureSpec.EXACTLY),
            )
            layout(0, 0, 640, 360)
        }

    @Test
    fun exclusiveGesturesAndReset() {
        val viewer = frame()
        val zoom = viewer.zoom
        zoom.zoom(3f, 0f, 0f)
        assertEquals(1f, viewer.videoOutput.scaleX, 0f)
        zoom.enabled = true
        zoom.zoom(2f, 0f, 0f)
        assertEquals(320f, viewer.videoOutput.translationX, 0f)
        zoom.reset()
        assertEquals(0f, viewer.videoOutput.translationX, 0f)
        assertEquals(1f, viewer.videoOutput.scaleY, 0f)
    }

    @Test
    fun clampAndIgnoreCorruptedScale() {
        val viewer = frame()
        val zoom = viewer.zoom
        zoom.enabled = true
        zoom.zoom(9f, 320f, 180f)
        zoom.zoom(Float.NaN, 0f, 0f)
        assertEquals(4f, viewer.videoOutput.scaleX, 0f)
        assertEquals(0f, viewer.videoOutput.translationX, 0f)
        zoom.zoom(0.1f, 0f, 0f)
        assertEquals(1f, viewer.videoOutput.scaleX, 0f)
    }
}
