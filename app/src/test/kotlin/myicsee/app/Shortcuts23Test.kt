package myicsee.app

import myicsee.app.camera.CameraShortcut
import myicsee.app.camera.PendingShortcut
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Shortcuts23Test {
    @Test
    fun shortcutsRespectTheLensAndControlProtocol() {
        assertEquals(CameraShortcut.PAN, CameraShortcut.read("PAN", 0, false, false))
        assertEquals(CameraShortcut.LIGHT, CameraShortcut.read("LIGHT", 0, true, true))
        assertEquals(CameraShortcut.PAN, CameraShortcut.read("PAN", 1, true, true))
        assertNull(CameraShortcut.read("LIGHT", 1, true, true))
        assertNull(CameraShortcut.read("PAN", 1, false, true))
        assertNull(CameraShortcut.read("PAN", 1, true, false))
        assertNull(CameraShortcut.read("PAN", -1, true, true))
        assertNull(CameraShortcut.read("UNSUPPORTED", 0, true, true))
    }

    private fun second() = PendingShortcut(CameraShortcut.PAN, "first", 1, 2000)

    @Test
    fun aFrameFromTheOtherLensDoesNotOpenTheControl() {
        val action = second()
        assertNull(action.take("first", 1, 0, 2050))
        assertEquals(CameraShortcut.PAN, action.take("first", 1, 1, 2200))
        assertNull(action.take("first", 1, 1, 2600))
    }

    @Test
    fun cancellationTimeAndNavigationInvalidatePendingTools() {
        val action = second()
        action.cancel()
        assertNull(action.take("first", 1, 1, 2001))
        assertNull(second().take("first", 1, 1, 17001))
        assertNull(second().take("first", 1, 1, 1800))
        val moved = second()
        assertNull(moved.take("other", 1, 1, 3000))
        assertNull(moved.take("first", 1, 1, 3100))
        val changedLens = second()
        assertNull(changedLens.take("first", 0, 0, 3000))
        assertNull(changedLens.take("first", 1, 1, 3100))
    }

    @Test
    fun networkModeIsNotEvidenceThatTheTwoConnectionsAreAvailable() {
        assertEquals(NetworkChoice.LOCAL, NetworkChoice.current(false, true))
        assertEquals(NetworkChoice.VPN, NetworkChoice.current(true, false))
        assertEquals(NetworkChoice.AUTO, NetworkChoice.current(true, true))
        assertFalse(NetworkChoice.AUTO.available(true, false))
        assertFalse(NetworkChoice.AUTO.available(false, true))
        assertTrue(NetworkChoice.AUTO.available(true, true))
        assertTrue(NetworkChoice.VPN.available(false, true))
        assertFalse(NetworkChoice.VPN.available(true, false))
        assertTrue(NetworkChoice.LOCAL.available(false, false))
    }
}
