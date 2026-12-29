package myicsee.app.camera

import android.os.Looper
import androidx.activity.ComponentActivity
import kotlinx.coroutines.awaitCancellation
import myicsee.app.R
import myicsee.core.PlaybackAdmission
import myicsee.core.PlaybackKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Synthetic reads only. No connections or hardware decoders are required. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class CameraWallAndroidTest {
    private val hall = WallSource(SavedCamera("hall", "Hall", "192.168.10.1", true), 0)
    private val entry = WallSource(SavedCamera("entry", "Entry", "192.168.10.2", false), 0)

    @Test
    fun selectionRetiresOnlyOnePendingPlayerAndReleasesLastLeaseOnStop() {
        val controller =
            Robolectric
                .buildActivity(ComponentActivity::class.java)
                .create()
                .start()
                .resume()
        val host = controller.get()
        val gate = PlaybackAdmission()
        val owner = WallAdmission(gate)
        val a = CameraWallTile(host, 0, hall, owner) { awaitCancellation() }
        val b = CameraWallTile(host, 1, entry, owner) { awaitCancellation() }
        try {
            a.start()
            b.start()
            assertTrue(a.active && b.active)
            assertNotSame(a.frame, b.frame)
            a.select(hall.copy(lens = 1))
            assertFalse(a.active)
            assertTrue(b.active)
            assertEquals(PlaybackKind.FULLSCREEN, gate.current())
            b.stop()
            assertNull(gate.current())
            controller.pause()
            a.start()
            assertFalse(a.active)
        } finally {
            a.stop()
            b.stop()
            controller.stop().destroy()
        }
    }

    @Test
    fun oneMissingProfileLeavesOtherSlotAloneAndLateCallbacksAreIgnored() {
        val controller =
            Robolectric
                .buildActivity(ComponentActivity::class.java)
                .create()
                .start()
                .resume()
        val host = controller.get()
        val owner = WallAdmission(PlaybackAdmission())
        val a = CameraWallTile(host, 0, hall, owner) { null }
        val b = CameraWallTile(host, 1, entry, owner) { awaitCancellation() }
        try {
            b.start()
            a.start()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(a.active)
            assertEquals(R.string.unreadable, a.error)
            b.failed(LiveCameraStream(1, b), R.string.camera_preview_timeout)
            assertTrue(b.active)
            assertEquals(0, b.error)
        } finally {
            a.stop()
            b.stop()
            controller.pause().stop().destroy()
        }
    }
}
