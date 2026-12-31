package myicsee.app.camera

import android.app.Activity
import android.content.Intent
import android.widget.TextView
import androidx.core.view.allViews
import myicsee.app.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35], qualifiers = "ru-rRU-w320dp-h640dp-normal-long-night-xhdpi")
class SingleViewerAndroidTest {
    private val cameras = List(3) { index ->
        checkNotNull(CameraProfile.of(CameraProfile.newId(), "Test$index", "rtsp://192.168.9.2:554/main", "", ""))
    }

    @Test fun moreThanOneCameraStillHasOneFrameAndNoLayoutSelector() {
        val controller = Robolectric.buildActivity(Activity::class.java).create()
        try {
            val host = controller.get()
            val ui = LivePreviewUi(host)
            ui.buildGrid(cameras, 1, false)
            host.setContentView(ui.layout)
            ui.more.performClick()
            assertTrue(ui.prev.isEnabled && ui.next.isEnabled)
            assertEquals(1, ui.layout.allViews.filterIsInstance<CameraVideoFrame>().count())
            assertFalse(ui.layout.allViews.filterIsInstance<TextView>().any { it.text.toString().startsWith("Ячеек") })
            if (SdkEntry.enabled && !CloudProvider.AVAILABLE) {
                assertSame(ui.controlPanel, ui.configuration.parent)
                assertEquals(host.getString(R.string.camera26_configure), ui.configuration.text.toString())
            }
        } finally { controller.destroy() }
    }

    @Test fun legacyIntentCannotRestoreAnOldGrid() {
        val intent = Intent(RuntimeEnvironment.getApplication(), CameraPreviewActivity::class.java)
            .putExtra(CameraPreviewActivity.EXTRA_ID, cameras[1].id)
            .putExtra("camera_grid_mode", 4)
        val controller = Robolectric.buildActivity(CameraPreviewActivity::class.java, intent)
        val host = controller.get()
        ReflectionHelpers.getField<MutableList<CameraProfile>>(host, "cameras").addAll(cameras)
        controller.create()
        try {
            val ui = ReflectionHelpers.getField<LivePreviewUi>(host, "ui")
            assertSame(cameras[1], host.camera)
            assertEquals(1, ui.layout.allViews.filterIsInstance<CameraVideoFrame>().count())
            assertTrue(ui.prev.isEnabled && ui.next.isEnabled)
        } finally { controller.destroy() }
    }

    @Test fun pauseOnlyReturnBeforeTheFirstFrameOffersAnExplicitRetry() {
        val intent = Intent(RuntimeEnvironment.getApplication(), CameraPreviewActivity::class.java)
            .putExtra(CameraPreviewActivity.EXTRA_ID, cameras[0].id)
        val controller = Robolectric.buildActivity(CameraPreviewActivity::class.java, intent)
        val host = controller.get()
        ReflectionHelpers.getField<MutableList<CameraProfile>>(host, "cameras").addAll(cameras)
        controller.create()
        // Start from a restored selection without opening a socket or invoking a decoder.
        ReflectionHelpers.setField(host, "returning", true)
        controller.start().resume()
        try {
            val ui = ReflectionHelpers.getField<LivePreviewUi>(host, "ui")
            ui.showRetry(false)
            ReflectionHelpers.setField(host, "handingOff", true)
            controller.pause().resume()
            assertTrue(ui.retry.isEnabled)
            assertEquals(host.getString(R.string.camera_preview_paused), ui.status.text.toString())
            assertNull(ReflectionHelpers.getField<Any?>(host, "lease"))
            assertFalse(ReflectionHelpers.getField<Boolean>(host, "handingOff"))
        } finally { controller.pause().stop().destroy() }
    }
}
