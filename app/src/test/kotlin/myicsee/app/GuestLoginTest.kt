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
