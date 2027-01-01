package myicsee.app.camera

import kotlin.test.*

class OpticalDelayTest {
    @Test fun delayIsIndependentOfNetworkAndWallClocks() {
        assertEquals(375L, OpticalDelay.estimate("564", 6000, 6030))
        for (invalid in listOf("-1", "6.0", "000", "610", "0001", "xyz", "")) {
            assertNull(OpticalDelay.estimate(invalid, 6000, 6010))
        }
        assertNull(OpticalDelay.estimate("555", 6000, 6140))
        assertNull(OpticalDelay.estimate("555", 6000, 5980))
    }

    @Test fun onlyListsNumericFieldsAndKnownCodecLabels() {
        val raw = LivePlaybackReport(LiveDecoder("rtsp://private:pw@camera", true, false, false),
            456, 1, 200, 80, 97, 96)
        val report = OpticalDelay.report(35, true, true, false, raw, 400)
        assertFalse(report.contains("private"))
        assertFalse(report.contains("97"))
        assertTrue(report.contains("first_frame_ms=456"))
        assertTrue(report.contains("optical_estimate_ms=400"))
        assertFalse(OpticalDelay.report(35, true, false, false, null, null).contains("optical_estimate"))
    }
}
