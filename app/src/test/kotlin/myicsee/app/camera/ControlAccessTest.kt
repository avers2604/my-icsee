package myicsee.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlAccessTest {
    private val id = CameraProfile.newId()

    private fun camera(
        name: String = "Entry",
        key: String = id,
        host: String = "192.168.10.13",
        password: String = "viewing",
    ) = checkNotNull(CameraProfile.of(key, name, "rtsp://$host/live", "viewer", password))

    @Test
    fun legacyAndForgottenSettingsUseClassicTransport() {
        val camera = camera()
        val old = checkNotNull(CameraProfile.of(id, "Control", "rtsp://192.168.10.13/", "operator", "test"))
        val classic = ControlAccess.restore(camera, old)
        assertFalse(classic.compatible)
        assertEquals("operator", classic.profile.user)
        val forgotten = ControlAccess.restore(camera, null)
        assertSame(camera, forgotten.profile)
        assertFalse(forgotten.compatible)
    }

    @Test
    fun sameLoginFollowsVideoWithoutSavingAnotherPassword() {
        val original = camera()
        val record = checkNotNull(ControlAccess.record(original, original.user, original.password, true))
        assertTrue(record.user.isEmpty() && record.password.isEmpty())
        val edited = camera(name = "Door", password = "changed")
        val access = ControlAccess.restore(edited, record)
        assertTrue(access.compatible)
        assertSame(edited, access.profile)
        assertFalse(access.toString().contains(edited.password))
    }

    @Test
    fun customLoginAndModeAreScopedToBothIdAndHost() {
        val camera = camera()
        val saved = checkNotNull(ControlAccess.record(camera, "operator", "test", true))
        val access = ControlAccess.restore(camera, saved)
        assertTrue(access.compatible)
        assertEquals("operator", access.profile.user)
        assertEquals("test", access.profile.password)
        for (different in listOf(camera(host = "192.168.10.14"), camera(key = CameraProfile.newId()))) {
            val current = ControlAccess.restore(different, saved)
            assertFalse(current.compatible)
            assertSame(different, current.profile)
        }
    }

    @Test
    fun compatibilityCanBeDisabledAndGuestDoesNotInheritVideoCredentials() {
        val camera = camera()
        for (compatible in listOf(true, false)) {
            val saved = checkNotNull(ControlAccess.record(camera, "", "", compatible))
            val restored = ControlAccess.restore(camera, saved)
            assertEquals(compatible, restored.compatible)
            assertEquals("", restored.profile.user)
            assertEquals("", restored.profile.password)
        }
    }
}
