package myicsee.app.camera

import kotlin.test.*

class ManualConnectionTest {
    @Test fun resolvesOnlyCanonicalPrivateAddressesWithoutLookup() {
        assertEquals(Candidate("10.0.0.1", "http://10.0.0.1:8899/onvif/device_service"),
            ManualConnection.onvif(" 10.0.0.1:8899 "))
        assertEquals("https://172.31.0.1/Device",
            ManualConnection.onvif("https://172.31.0.1/Device")?.service)
        assertEquals("http://192.168.1.1/onvif/device_service", ManualConnection.onvif("192.168.1.1/")?.service)
        for (invalid in listOf("", "camera.local", "127.0.0.1", "172.32.0.1", "169.254.1.1",
            "10.1.1.01", "10.0.0.1:0", "10.0.0.1:65536", "10.1.1.1/%2f", "10.1.1.1/../service",
            "http://user@10.0.0.1/onvif", "rtsp://10.0.0.1/live", "10.0.0.1/p?q=1", "10.0.0.1/#f",
            "http://10.1.1.1:0080/test", "10.0.0.1/" + "a".repeat(513))) {
            assertNull(ManualConnection.onvif(invalid))
        }
    }

    @Test fun manualStreamIsPathOnlyAndDoesNotInventCapabilities() {
        val endpoint = "rtsp://10.0.0.2:554/live/main"
        val camera = assertNotNull(ManualConnection.profile(endpoint, " Door ", "user", "secret"))
        assertEquals("Door", camera.name)
        assertFalse(camera.hasOnvif())
        assertFalse(camera.hasSecondLens())
        assertEquals(endpoint, camera.endpoint)
        assertNotNull(ManualConnection.profile(endpoint, "Door", "", ""))
        assertNull(ManualConnection.profile(endpoint, "Door", "", "secret"))
        assertNull(ManualConnection.profile(endpoint, "Door", "bad:user", "secret"))
        for (bad in listOf("rtsp://u:p@10.0.0.2/live", "rtsp://camera.local/live", "rtsp://127.0.0.1/live",
            "rtsp://10.0.0.2", "rtsp://10.0.0.2:70000/live", "rtsp://10.0.0.2/%2e", "rtsp://10.0.0.2/a/../b",
            "$endpoint?token=redacted", "$endpoint#fragment", "$endpoint/secret=value")) {
            assertNull(ManualConnection.stream(bad))
        }
    }

    @Test fun renamePreservesCredentialsAndBothSources() {
        val first = assertNotNull(ManualConnection.profile("rtsp://10.0.0.2/a", "Before", "user", "secret"))
        val pair = assertNotNull(first.withOnvif("http://10.0.0.2/onvif", "primary")
            ?.withSecondLens("one", "two", "rtsp://10.0.0.2/b", "secondary"))
        for (bad in listOf("", "  ", "x".repeat(41), "a\nb")) assertNull(pair.renamed(bad))
        val after = assertNotNull(pair.renamed(" After "))
        assertEquals(pair.id, after.id)
        assertEquals("After", after.name)
        assertEquals("Before", pair.name)
        assertEquals(pair.endpoint, after.endpoint)
        assertEquals(pair.profileToken, after.profileToken)
        assertEquals(pair.secondSource, after.secondSource)
        val lens = assertNotNull(after.secondLens())
        assertEquals("secondary", lens.profileToken)
        assertEquals(pair.secondEndpoint, lens.endpoint)
        assertEquals(pair.user, lens.user)
        assertEquals(pair.password, lens.password)
        assertEquals(pair.deviceService, lens.deviceService)
    }
}
