package myicsee.app.camera

import org.junit.Assert.*
import org.junit.Test

class SdkAccessTest {
    @Test fun handleChangesAndRebootsRequireReconfirmationEvenWhenTheAddressIsUnchanged() {
        val recent = SdkRecent()
        val saved = SdkAccess.token(SdkAccess.scoped("entry", 5, 123L), recent)
        assertTrue(SdkAccess.matches(saved, SdkAccess.scoped("entry", 5, 123L), recent))
        assertFalse(SdkAccess.matches(saved, SdkAccess.scoped("entry", 5, 456L), recent))
        assertFalse(SdkAccess.matches(saved, SdkAccess.scoped("entry", 6, 123L), recent))
        assertNull(SdkAccess.scoped("entry", -1, 123L))
        assertNull(SdkAccess.scoped("entry", 5, null))
        assertNull(SdkAccess.scoped(null, 5, 123L))
    }

    @Test fun noConsentWithoutAnExactSavedProfilePortAndChannel() {
        val recent = SdkRecent(24567, 1)
        val token = SdkAccess.token("video/control", recent)
        assertTrue(SdkAccess.matches(token, "video/control", recent))
        assertFalse(SdkAccess.matches(null, null, recent))
        assertFalse(SdkAccess.matches(token, "changed/control", recent))
        assertFalse(SdkAccess.matches(token, "video/-", recent))
        assertFalse(SdkAccess.matches(token, "video/control", SdkRecent(34567, 1)))
        assertFalse(SdkAccess.matches(token, "video/control", SdkRecent(24567, 0)))
        assertNull(SdkAccess.token(null, recent))
    }

    @Test fun allShortcutsRequireAnApprovedDirectNetworkAndUnambiguousSource() {
        for (command in listOf(CameraCommand.PAN, CameraCommand.LIGHT, CameraCommand.TALK, CameraCommand.ARCHIVE)) {
            for (bits in 0..15) {
                fun bit(index: Int) = (bits and (1 shl index)) != 0
                assertEquals(bits == 12, SdkAccess.route(command, bits and 1, bit(1), bit(2), bit(3)))
            }
        }
        assertFalse(SdkAccess.route(CameraCommand.VIDEO, 0, false, true, true))
    }

    @Test fun settingsCanAskForConsentButCannotOverrideNetworkOrLens() {
        for (cmd in listOf(CameraCommand.CONNECTION, CameraCommand.CONFIGURE)) {
            assertTrue(SdkAccess.route(cmd, 0, true, true, false))
            assertFalse(SdkAccess.route(cmd, 0, false, false, true))
            assertFalse(SdkAccess.route(cmd, 1, true, true, true))
        }
    }

    @Test fun cardNeverGeneratesAnImplicitCommandOnLiveOpen() {
        assertNull(CameraCommand.quick(false, null))
        assertEquals(CameraCommand.PAN, CameraCommand.quick(false, CameraShortcut.PAN))
        assertEquals(CameraCommand.LIGHT, CameraCommand.quick(false, CameraShortcut.LIGHT))
        assertEquals(CameraCommand.ARCHIVE, CameraCommand.quick(true, null))
    }
}
