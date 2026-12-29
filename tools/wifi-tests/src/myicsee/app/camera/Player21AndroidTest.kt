package myicsee.app.camera

import android.app.Activity
import android.content.Intent
import android.view.View
import android.view.View.MeasureSpec
import myicsee.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ru-rRU-w320dp-h640dp-normal-long-night-xhdpi")
class Player21AndroidTest {
    private val camera = checkNotNull(CameraProfile.of(CameraProfile.newId(), "Test", "rtsp://192.168.8.23:554/main", "", ""))

    @Test
    fun essentialsHaveFullTouchTargetsAndExpandingToolsPreservesVideo() {
        val controller = Robolectric.buildActivity(Activity::class.java).create()
        try {
            val host = controller.get()
            val ui = LivePreviewUi(host)
            ui.buildGrid(listOf(camera), 0, 1, false) { error("Unexpected camera selection") }
            host.setContentView(ui.layout)
            ui.presentRegion(FrameRegion.FULL, true)
            ui.panControls(true, true)
            val surface = ui.first.surface
            ui.layout.measure(
                MeasureSpec.makeMeasureSpec(640, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(1280, MeasureSpec.EXACTLY),
            )
            ui.layout.layout(0, 0, 640, 1280)
            val minSize = LiveLayout.dp(host, 48)
            for (button in listOf(ui.control, ui.audio, ui.actions.photo, ui.actions.record, ui.archive, ui.more)) {
                assertTrue(button.text.toString(), button.width >= minSize && button.height >= minSize)
            }
            assertEquals(View.GONE, ui.advanced.visibility)
            assertTrue(ui.more.performClick())
            assertEquals(View.VISIBLE, ui.advanced.visibility)
            assertTrue(ui.collapseActions())
            assertFalse(ui.collapseActions())
            assertSame(surface, ui.first.surface)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun archiveShortcutStartsWithoutALiveLeaseAndIsConsumedOnce() {
        val intent =
            Intent(RuntimeEnvironment.getApplication(), CameraPreviewActivity::class.java)
                .putExtra(CameraPreviewActivity.EXTRA_ID, camera.id)
                .putExtra(CameraPreviewActivity.EXTRA_QUICK_ARCHIVE, true)
        val controller = Robolectric.buildActivity(CameraPreviewActivity::class.java, intent)
        val host = controller.get()
        ReflectionHelpers.getField<MutableList<CameraProfile>>(host, "cameras").add(camera)
        controller.create().start()
        assertNull(ReflectionHelpers.getField<Any?>(host, "lease"))
        controller.resume()
        try {
            val ui = ReflectionHelpers.getField<LivePreviewUi>(host, "ui")
            assertTrue(ReflectionHelpers.getField<Any?>(host, "dialog") is DvripArchiveDialog)
            assertEquals(host.getString(R.string.player21_play), ui.retry.text.toString())
            controller.pause().resume()
            assertNull(ReflectionHelpers.getField<Any?>(host, "dialog"))
            assertNull(ReflectionHelpers.getField<Any?>(host, "lease"))
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
