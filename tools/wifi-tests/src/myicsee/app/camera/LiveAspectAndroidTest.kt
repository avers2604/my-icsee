package myicsee.app.camera

import android.app.Activity
import android.view.View
import android.view.View.MeasureSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Actual portrait view hierarchy, without a network or decoder. All dimensions below are physical pixels. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35], qualifiers = "ru-rRU-w354dp-h680dp-normal-long-night-xhdpi")
class LiveAspectAndroidTest {
    private fun preview(
        dual: Boolean = false,
        block: (LivePreviewUi) -> Unit,
    ) {
        val camera =
            checkNotNull(
                CameraProfile
                    .of(CameraProfile.newId(), "Camera", "rtsp://192.168.8.23:554/main", "", "")
                    ?.withOnvif("http://192.168.8.23:8899/onvif/device_service", "main")
                    ?.withSecondLens("one", "two", "rtsp://192.168.8.23:554/second", "secondary"),
            )
        val controller = Robolectric.buildActivity(Activity::class.java).create()
        try {
            val host = controller.get()
            val ui = LivePreviewUi(host)
            ui.buildGrid(listOf(camera), 0, dual)
            host.setContentView(ui.layout)
            block(ui)
        } finally {
            controller.destroy()
        }
    }

    private fun LivePreviewUi.measurePortrait(
        width: Int = 707,
        height: Int = 1360,
    ) {
        layout.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
        layout.layout(0, 0, width, height)
        assertTrue(body.width > 0 && body.height > 0)
    }

    private fun LivePreviewUi.fillsWidth(
        expectedAspect: Double,
        frame: CameraVideoFrame = first,
    ) {
        val width = body.width.toDouble()
        val expectedHeight = width / expectedAspect
        assertEquals(width, frame.width.toDouble(), 1.0)
        assertEquals(expectedHeight, frame.height.toDouble(), 2.0)
        assertEquals(width, frame.videoOutput.width.toDouble(), 2.0)
        assertEquals(expectedHeight, frame.videoOutput.height.toDouble(), 2.0)
        assertEquals(View.VISIBLE, scroll.visibility)
        assertTrue(scroll.height > 0 && scroll.bottom <= body.height)
    }

    @Test
    fun fullCompositeFitsThePhoneBeforeChoosingAnyCropWithTrackingVisible() =
        preview { ui ->
            ui.measurePortrait()
            val frame = ui.first
            val stop = VisionStop(frame)
            val children = frame.childCount
            frame.videoSize(2304, 2592, 1f)
            stop.show { stop.close() }
            ui.measurePortrait()
            assertEquals(FrameRegion.FULL, frame.region)
            ui.fillsWidth(8.0 / 9)
            assertEquals(707, frame.surface.width)
            assertEquals(795, frame.surface.height)
            assertEquals(children, frame.childCount)
            val headerButton = checkNotNull(frame.visionStop)
            assertEquals(View.VISIBLE, headerButton.visibility)
            assertTrue(headerButton.performClick())
            assertEquals(View.GONE, headerButton.visibility)
            ui.measurePortrait()
            ui.fillsWidth(8.0 / 9)
        }

    @Test
    fun stackedStreamAndBothCropsRemeasureWithoutChangingTheViewport() =
        preview { ui ->
            ui.measurePortrait()
            ui.first.videoSize(2304, 2592, 1f)
            ui.first.selectRegion(FrameRegion.STACK)
            ui.measurePortrait()
            ui.fillsWidth(8.0 / 9)
            val surface = ui.first.surface
            for (region in listOf(FrameRegion.TOP, FrameRegion.BOTTOM)) {
                ui.first.selectRegion(region)
                ui.measurePortrait()
                ui.fillsWidth(16.0 / 9)
            }
            ui.first.selectRegion(FrameRegion.STACK)
            ui.measurePortrait()
            ui.fillsWidth(8.0 / 9)
            assertSame(surface, ui.first.videoOutput)
        }

    @Test
    fun conventionalAndFourByThreeVideoFollowTheDecoderAndResizes() =
        preview { ui ->
            ui.first.videoSize(1920, 1080, 1f)
            ui.measurePortrait()
            ui.fillsWidth(16.0 / 9)
            ui.first.videoSize(640, 480, 1f)
            ui.measurePortrait()
            ui.fillsWidth(4.0 / 3)
            ui.measurePortrait(562, 1120)
            ui.fillsWidth(4.0 / 3)
            ui.measurePortrait()
            ui.fillsWidth(4.0 / 3)
        }

    @Test
    fun shortViewportKeepsControlsAndRestoresProportionsAfterFocus() =
        preview { ui ->
            ui.first.videoSize(2304, 2592, 1f)
            val output = ui.first.videoOutput
            ui.measurePortrait(707, 760)
            assertTrue(ui.scroll.height > 0 && ui.scroll.bottom <= ui.body.height)
            assertTrue(output.height > 0 && output.height <= ui.first.height)
            assertEquals(output.height * 8.0 / 9, output.width.toDouble(), 2.0)
            ui.showFocus(true, false)
            ui.measurePortrait()
            assertEquals(View.GONE, ui.scroll.visibility)
            assertEquals(ui.body.width.toDouble(), output.width.toDouble(), 2.0)
            assertEquals(output.width * 9.0 / 8, output.height.toDouble(), 2.0)
            ui.showFocus(false, false)
            ui.measurePortrait()
            ui.fillsWidth(8.0 / 9)
            assertSame(output, ui.first.videoOutput)
        }

    @Test
    fun idleFullscreenPreservesTheVideoAndAlwaysKeepsStopAndRecoveryVisible() =
        preview { ui ->
            val header = ui.focusButton.parent as View
            val output = ui.first.videoOutput
            ui.idleHeader(true)
            assertFalse(ui.controlsHidden)
            ui.showFocus(true, false)
            ui.idleHeader(true)
            ui.measurePortrait()
            assertTrue(ui.controlsHidden)
            assertEquals(View.GONE, header.visibility)
            assertSame(output, ui.first.videoOutput)
            ui.idleHeader(false)
            assertEquals(View.VISIBLE, header.visibility)
            val stop = VisionStop(ui.first)
            stop.show { stop.close() }
            ui.idleHeader(true)
            assertFalse(ui.controlsHidden)
            assertEquals(View.VISIBLE, header.visibility)
            stop.close()
            ui.actions.stop.visibility = View.VISIBLE
            ui.idleHeader(true)
            assertFalse(ui.controlsHidden)
            ui.actions.stop.visibility = View.GONE
            ui.overlay.toggle.isSelected = true
            ui.idleHeader(true)
            assertFalse(ui.controlsHidden)
            ui.overlay.toggle.isSelected = false
            ui.showRetry(true)
            ui.idleHeader(true)
            assertFalse(ui.controlsHidden)
            ui.showRetry(false)
            ui.idleHeader(true)
            assertTrue(ui.controlsHidden)
            ui.showFocus(false, false)
            assertEquals(View.VISIBLE, header.visibility)
            assertFalse(ui.controlsHidden)
        }

    @Test
    fun independentLensesHaveTwoFullWidthVideoRowsAndRoomForTheirLabels() =
        preview(dual = true) { ui ->
            val second = checkNotNull(ui.second)
            ui.first.videoSize(1920, 1080, 1f)
            second.videoSize(1280, 720, 1f)
            ui.measurePortrait(707, 1640)
            ui.fillsWidth(16.0 / 9)
            ui.fillsWidth(16.0 / 9, second)
            val label = checkNotNull(ui.secondStatus)
            assertTrue(label.height > 0 && label.top >= ui.first.bottom && second.top >= label.bottom)
            assertNotSame(ui.first.videoOutput, second.videoOutput)
        }
}
