package myicsee.app.camera

import org.junit.Assert.*
import org.junit.Test

class SdkLensLinks29Test {
    private val scope = checkNotNull(SdkAccess.scoped("profile/login", 5, 123L))
    private val target = SdkRecent(34567, 3)
    private val saved = SdkLensLinks.encode(scope, 1, target)
    private val link = checkNotNull(SdkLensLinks.decode(scope, 1, target.port, saved))

    @Test fun sourcePortLoginNetworkAndBootArePinned() {
        assertEquals(target, link.target)
        assertEquals(1, link.lens)
        assertNull(SdkLensLinks.decode(scope, 0, target.port, saved))
        assertNull(SdkLensLinks.decode(scope, 1, 56789, saved))
        assertNull(SdkLensLinks.decode(scope, 1, target.port, "0." + saved.substringAfter('.')))
        assertNull(SdkLensLinks.decode(scope, 1, target.port, "broken"))
        for (other in listOf(null, SdkAccess.scoped("profile/login", 6, 123L),
            SdkAccess.scoped("profile/login", 5, 456L), SdkAccess.scoped("changed", 5, 123L))) {
            assertNull(SdkLensLinks.decode(other, 1, target.port, saved))
        }
    }

    @Test fun channelAndLensAreOneToOneAndNeverImplicitlyReassigned() {
        val current = listOf(link)
        assertFalse(SdkLensLinks.canBind(current, 0, target))
        assertFalse(SdkLensLinks.canBind(current, 1, SdkRecent()))
        assertFalse(SdkLensLinks.canBind(current, 2, SdkRecent()))
        assertTrue(SdkLensLinks.canBind(current, 0, SdkRecent()))
    }

    @Test fun aMotorRequiresAnObservedIndependentView() {
        for (role in listOf<PtzViewRole?>(null) + PtzViewRole.entries) {
            assertEquals(role == PtzViewRole.MOVING, SdkLensLinks.supports(CameraCommand.PAN, role))
            assertFalse(SdkLensLinks.supports(CameraCommand.VIDEO, role))
            assertFalse(SdkLensLinks.supports(CameraCommand.CONFIGURE, role))
            for (cmd in listOf(CameraCommand.TALK, CameraCommand.ARCHIVE, CameraCommand.LIGHT)) {
                assertEquals(role == null || role == PtzViewRole.MOVING || role == PtzViewRole.OVERVIEW,
                    SdkLensLinks.supports(cmd, role))
            }
        }
    }
}
