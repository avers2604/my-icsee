package myicsee.app.camera;

import org.junit.Test;
import static org.junit.Assert.*;

public class CameraLanTest {
    @Test public void neverTreatTunnelOrMobileAsPhysicalLan() {
        assertTrue(CameraLan.isDirect(false, true, false, false));
        assertTrue(CameraLan.isDirect(false, false, true, false));
        assertFalse(CameraLan.isDirect(true, true, false, false));
        assertFalse(CameraLan.isDirect(true, false, true, false));
        assertFalse(CameraLan.isDirect(false, false, false, true));
        assertFalse(CameraLan.isDirect(false, true, false, true));
        assertFalse(CameraLan.isDirect(false, false, false, false));
    }
}
