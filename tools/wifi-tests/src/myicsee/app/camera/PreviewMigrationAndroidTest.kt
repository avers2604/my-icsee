package myicsee.app.camera

import android.app.Activity
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** No sockets or media decoders. Switching the layout must keep its selected lens surface. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class PreviewMigrationAndroidTest {
    private val camera =
        checkNotNull(
            CameraProfile
                .of(CameraProfile.newId(), "Test", "rtsp://192.168.8.23:554/main", "", "")
                ?.withOnvif("http://192.168.8.23:8899/onvif/device_service", "main")
                ?.withSecondLens("one", "two", "rtsp://192.168.8.23:554/second", "secondary"),
        )

    @Test
    fun twoSurfacesSurviveFullscreenAndAreDetachedWhenSwitchingMode() {
        val controller = Robolectric.buildActivity(Activity::class.java).create()
        try {
            val host = controller.get()
            val ui = LivePreviewUi(host)
            ui.buildGrid(listOf(camera), 0, 1, true) { error("Unexpected selection") }
            host.setContentView(ui.layout)
            val first = ui.first.surface
            val second = checkNotNull(ui.second).surface
            assertNotSame(first, second)
            ui.showFocus(true, false)
            assertEquals(View.GONE, ui.scroll.visibility)
            ui.showFocus(false, false)
            assertEquals(View.VISIBLE, ui.scroll.visibility)
            assertSame(first, ui.first.surface)
            assertSame(second, ui.second?.surface)
            ui.buildGrid(listOf(camera), 0, 1, false) { error("Unexpected selection") }
            assertNull(ui.second)
            assertNull(ui.secondStatus)
            assertNull((second.parent as CameraVideoFrame).parent)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun unknownCameraClosesBeforePlaybackAndSupportsTeardown() {
        val controller = Robolectric.buildActivity(CameraPreviewActivity::class.java).create()
        try {
            assertTrue(controller.get().isFinishing)
        } finally {
            controller.destroy()
        }
    }
}
