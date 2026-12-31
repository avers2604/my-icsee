package myicsee.app.camera

import myicsee.app.R
import myicsee.core.PlaybackAdmission
import myicsee.core.PlaybackKind
import org.junit.Assert.*
import org.junit.Test

class Stream28Test {
    @Test
    fun onlyPlayedNetworkFailuresArmLateReturn() {
        for (error in listOf(
            R.string.live_rtsp_401, R.string.live_rtsp_403, R.string.live_rtsp_auth_format,
            R.string.live_rtsp_404, R.string.live_rtsp_no_frame, R.string.live_rtsp_rejected,
            R.string.camera_preview_credentials, R.string.stream_light_denied,
            R.string.live_stream_unsupported, R.string.unreadable, R.string.playback_resources_busy,
        )) {
            assertFalse(waitForLiveReturn(error, true, true))
        }
        for (error in listOf(
            R.string.live_rtsp_stalled, R.string.live_rtsp_timeout, R.string.live_rtsp_socket,
            R.string.home_vpn_lost, R.string.camera_preview_network,
        )) {
            assertFalse(waitForLiveReturn(error, false, true))
            assertFalse(waitForLiveReturn(error, true, false))
            assertTrue(waitForLiveReturn(error, true, true))
        }
    }

    @Test
    fun returnIsOneShotAndIndependentOfUnrelatedNetworkEvents() {
        val gate = ReturnGate()
        repeat(30) { assertFalse(gate.accept(same = true, paired = false, late = false)) }
        gate.lost()
        assertFalse(gate.accept(same = false, paired = false, late = true))
        assertTrue(gate.accept(same = true, paired = false, late = false))
        gate.lost()
        assertFalse(gate.accept(same = true, paired = true, late = true))
        val vpn = ReturnGate()
        assertTrue(vpn.accept(same = false, paired = true, late = false))
        val timeout = ReturnGate()
        assertTrue(timeout.accept(same = true, paired = false, late = true))
        assertFalse(timeout.accept(same = true, paired = false, late = true))
    }

    @Test
    fun viewerReceivesExclusiveLeaseWithoutAnotherOwnerSlippingIn() {
        val gate = PlaybackAdmission()
        val admission = WallAdmission(gate)
        val a = WallSource(SavedCamera("a", "Hall", "192.168.10.2", false), 0)
        val b = WallSource(SavedCamera("b", "Entry", "192.168.10.3", true), 1)
        val first = checkNotNull(admission.enter(a))
        val second = checkNotNull(admission.enter(b))
        assertNull(second.takeLease())
        first.close()
        assertNull(first.takeLease())
        assertNull(gate.tryAcquire(PlaybackKind.CARD))
        val transferred = checkNotNull(second.takeLease())
        second.close()
        assertNull(second.takeLease())
        assertNull(gate.tryAcquire(PlaybackKind.ARCHIVE))
        assertNull(admission.enter(a))
        assertEquals(PlaybackKind.FULLSCREEN, gate.current())
        transferred.close()
        assertNull(gate.current())
    }

    @Test
    fun aChangedLoginEndpointOrLensInvalidatesSurfaceHandoff() {
        val id = CameraProfile.newId()
        fun saved(key: String = "test", path: String = "1", user: String = "demo", camera: String = id) =
            checkNotNull(CameraProfile.of(camera, "Test", "rtsp://192.168.10.4/$path", user, key))
        val before = saved()
        assertTrue(matchingLiveProfile(before, saved()))
        assertFalse(matchingLiveProfile(before, saved(user = "other")))
        assertFalse(matchingLiveProfile(before, saved(key = "changed")))
        assertFalse(matchingLiveProfile(before, saved(path = "2")))
        assertFalse(matchingLiveProfile(before, saved(camera = CameraProfile.newId())))
        val camera = checkNotNull(before.withOnvif("http://192.168.10.4:8899/onvif/device_service", "main"))
        val dual = checkNotNull(camera.withSecondLens("one", "two", "rtsp://192.168.10.4/3", "extra"))
        assertFalse(matchingLiveProfile(before, camera))
        assertFalse(matchingLiveProfile(camera, dual))
        assertFalse(matchingLiveProfile(dual, checkNotNull(dual.secondLens())))
        assertFalse(freshHandoff(-1))
        assertTrue(freshHandoff(0))
        assertTrue(freshHandoff(1_500))
        assertFalse(freshHandoff(1_501))
    }

    @Test
    fun oneTileAdaptsToRepeatedStallsAndRecoversOnlyAfterSteadyCoolVideo() {
        val first = AdaptivePolicy()
        val second = AdaptivePolicy()
        assertFalse(first.lower(1_000, true, false))
        assertFalse(first.lower(31_001, true, false))
        assertFalse(second.lower(31_100, true, false))
        assertTrue(first.lower(31_200, true, false))
        assertFalse(first.lower(31_300, true, true))
        assertFalse(first.restore(59_999, true, true))
        assertFalse(first.restore(60_000, false, true))
        assertFalse(first.restore(61_000, true, false))
        assertTrue(first.restore(61_500, true, true))
        assertFalse(first.lower(65_000, true, true))
        assertFalse(first.restore(90_000, true, true))
        assertFalse(second.restore(90_000, true, true))
    }

    @Test
    fun heatAloneCanReduceQualityWithoutAPlaybackError() {
        val policy = AdaptivePolicy()
        assertFalse(policy.lower(1, false, false))
        assertTrue(policy.lower(2, false, true))
        assertFalse(policy.lower(3, false, true))
        assertFalse(policy.restore(1_000_000, true, false))
    }
}
