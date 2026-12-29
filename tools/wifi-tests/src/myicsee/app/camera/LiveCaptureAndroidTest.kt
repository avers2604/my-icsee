package myicsee.app.camera

import android.app.Activity
import android.graphics.Rect
import android.provider.MediaStore.MediaColumns
import myicsee.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class LiveCaptureAndroidTest {
    @Test
    fun eachLensUsesOnlyItsOwnHalfOfTheProducer() {
        val size = LiveCaptureSize(640, 360)
        val whole = Rect(0, 0, 640, 360)
        for (region in listOf(
            FrameRegion.FULL,
            FrameRegion.PAIR,
            FrameRegion.STACK,
            FrameRegion.TOP,
            FrameRegion.LEFT,
        )) {
            assertEquals(whole, LiveCapturePixels.sourceRect(region, size))
        }
        assertEquals(Rect(0, 360, 640, 720), LiveCapturePixels.sourceRect(FrameRegion.BOTTOM, size))
        assertEquals(Rect(640, 0, 1280, 360), LiveCapturePixels.sourceRect(FrameRegion.RIGHT, size))
    }

    @Test
    fun mediaStartsPendingWithAnAnonymousNameAndNoCameraMetadata() {
        for (video in listOf(true, false)) {
            val values = LiveCaptureStore.metadata(video)
            val another = LiveCaptureStore.metadata(video)
            val folder = if (video) "Movies/My iCSee" else "Pictures/My iCSee"
            val mime = if (video) "video/mp4" else "image/jpeg"
            val suffix = if (video) ".mp4" else ".jpg"
            assertEquals(1, values.getAsInteger(MediaColumns.IS_PENDING))
            assertEquals(folder, values.getAsString(MediaColumns.RELATIVE_PATH))
            assertEquals(mime, values.getAsString(MediaColumns.MIME_TYPE))
            assertTrue(values.getAsString(MediaColumns.DISPLAY_NAME).endsWith(suffix))
            assertNotEquals(values[MediaColumns.DISPLAY_NAME], another[MediaColumns.DISPLAY_NAME])
            assertEquals(4, values.size())
        }
    }

    @Test
    fun unavailableFramesNeverStartRecordingOrPublishAnImage() {
        val controller = Robolectric.buildActivity(Activity::class.java).create()
        try {
            val host = controller.get()
            val frame = CameraVideoFrame(host)
            val capture = LiveCapture(host) { error("Unexpected recording state change") }
            capture.toggle(frame)
            assertFalse(capture.recording)
            capture.close()
            capture.photo(frame)
            assertEquals(host.getString(R.string.capture_unavailable), ShadowToast.getTextOfLatestToast())
            capture.close()
            assertFalse(capture.recording)
        } finally {
            controller.destroy()
        }
    }
}
