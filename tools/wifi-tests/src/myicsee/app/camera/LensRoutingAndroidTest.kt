package myicsee.app.camera

import android.app.Activity
import android.content.Intent
import android.view.View
import myicsee.app.R
import myicsee.core.ActiveLens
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

/** Synthetic cameras only. Activity creation stops before onStart so no network is needed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class LensRoutingAndroidTest {
    private val camera =
        checkNotNull(
            CameraProfile
                .of(CameraProfile.newId(), "Test", "rtsp://192.168.8.23:554/main", "", "")
                ?.withOnvif("http://192.168.8.23:8899/onvif/device_service", "main")
                ?.withSecondLens("one", "two", "rtsp://192.168.8.23:554/second", "secondary"),
        )

    @Test
    fun cardIntentAndPlayerTeardownKeepTheSecondLens() {
        val intent =
            Intent(RuntimeEnvironment.getApplication(), CameraPreviewActivity::class.java)
                .putExtra(CameraPreviewActivity.EXTRA_ID, camera.id)
                .putExtra(CameraPreviewActivity.EXTRA_LENS, 1)
        val controller = Robolectric.buildActivity(CameraPreviewActivity::class.java, intent)
        val host = controller.get()
        ReflectionHelpers.getField<MutableList<CameraProfile>>(host, "cameras").add(camera)
        controller.create()
        try {
            val lens = ReflectionHelpers.getField<ActiveLens>(host, "lens")
            val ui = ReflectionHelpers.getField<LivePreviewUi>(host, "ui")
            val secondary = ReflectionHelpers.getField<LiveCameraStream>(host, "secondary")
            assertEquals(1, lens.index)
            assertTrue(ui.secondSelect.isSelected)
            assertFalse(ui.control.isEnabled)
            host.failed(secondary, R.string.camera_preview_timeout)
            assertEquals(1, lens.index)
            assertFalse(ui.light.isEnabled)
            ReflectionHelpers.callInstanceMethod<Unit>(host, "release")
            assertEquals(1, lens.index)
            val chosen = ReflectionHelpers.callInstanceMethod<CameraProfile>(host, "activeProfile")
            assertEquals("secondary", chosen.profileToken)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun aSplitViewKeepsOneOutputWhenSwitchingHalvesAndRestoresTheWholeFrame() {
        val controller = Robolectric.buildActivity(Activity::class.java).create()
        try {
            val host = controller.get()
            val frame = CameraVideoFrame(host)
            val surface = frame.surface
            frame.selectRegion(FrameRegion.TOP)
            val texture = checkNotNull(frame.texture)
            assertEquals(View.GONE, surface.visibility)
            frame.selectRegion(FrameRegion.BOTTOM)
            assertSame(texture, frame.videoOutput)
            frame.selectRegion(frame.region.both())
            assertSame(surface, frame.videoOutput)
            assertEquals(View.VISIBLE, surface.visibility)
            assertNull(texture.parent)
            assertTrue(frame.region.split)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun cropPreferencesBelongToOneDevice() {
        val context = RuntimeEnvironment.getApplication()
        val secondId = CameraProfile.newId()
        FrameRegionPicker.save(context, camera.id, FrameRegion.LEFT)
        assertEquals(FrameRegion.LEFT, FrameRegionPicker.load(context, camera.id))
        assertEquals(FrameRegion.FULL, FrameRegionPicker.load(context, secondId))
        FrameRegionPicker.forget(context, camera.id)
        assertEquals(FrameRegion.FULL, FrameRegionPicker.load(context, camera.id))
    }
}
