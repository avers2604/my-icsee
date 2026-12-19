package myicsee.app

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GuestLoginTest {
    @Test fun loginValidationAllowsGuestAndNamedAccounts() {
        assertTrue(validCameraLogin("", ""))
        assertTrue(validCameraLogin("viewer", ""))
        assertTrue(validCameraLogin("viewer", "example"))
        assertFalse(validCameraLogin("", "example"))
        assertFalse(validCameraLogin(" ", ""))
        assertFalse(validCameraLogin("bad:user", ""))
    }
}

class DualModelStreamTest {
    @Test fun x3AcceptsOnlyPrivateNumericAddress() {
        val parser = myicsee.app.camera.ManualConnection
        kotlin.test.assertEquals("rtsp://192.168.8.23:554/1", parser.x3Stream("192.168.8.23"))
        for (invalid in listOf("127.0.0.1", "camera.local", "192.168.8.1:8080", "9.9.9.9", "10.0.0.2@10.0.0.1")) {
            kotlin.test.assertNull(parser.x3Stream(invalid))
        }
    }
}
