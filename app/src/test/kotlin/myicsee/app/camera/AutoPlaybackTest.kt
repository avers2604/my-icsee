package myicsee.app.camera

import myicsee.app.R
import myicsee.app.camera.OnvifMediaCodec.Profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class AutoPlaybackTest {
    private val anchor =
        checkNotNull(
            CameraProfile
                .of(CameraProfile.newId(), "Test", "rtsp://192.168.9.4:554/1", "", "")
                ?.withOnvif("http://192.168.9.4:8899/onvif/device_service", "main"),
        )

    @Test
    fun authenticationAndUnclassifiedFailuresNeverGenerateAnotherAttempt() {
        val failures =
            listOf(
                R.string.live_rtsp_401,
                R.string.live_rtsp_403,
                R.string.live_rtsp_auth_format,
                R.string.live_rtsp_busy,
                R.string.live_rtsp_rejected,
                R.string.live_rtsp_error,
                R.string.camera_preview_network,
                R.string.home_vpn_lost,
            )
        for (error in failures) {
            assertEquals(RecoveryStep.STOP, RecoveryBudget().next(error, true, true, false))
            assertEquals(RecoveryStep.STOP, RecoveryBudget().next(error, false, false, false))
        }
    }

    @Test
    fun routeHandoffCoversBufferingAndTransportFirstButNeverLoginFailures() {
        assertEquals(true, RecoveryBudget.resumable(true, false, null))
        assertEquals(true, RecoveryBudget.resumable(false, true, R.string.live_rtsp_socket))
        assertEquals(false, RecoveryBudget.resumable(false, false, R.string.live_rtsp_socket))
        assertEquals(false, RecoveryBudget.resumable(false, true, R.string.live_rtsp_401))
        assertEquals(false, RecoveryBudget.resumable(true, true, R.string.live_rtsp_403))
        assertEquals(false, RecoveryBudget.resumable(false, false, null))
    }

    @Test
    fun failedConnectionRecoveryIsBoundedIndependentlyForEachLens() {
        val budget = RecoveryBudget()
        val failure = R.string.live_rtsp_stalled
        assertEquals(RecoveryStep.RECONNECT, budget.next(failure, true, true, false))
        assertEquals(RecoveryStep.COMPATIBILITY, budget.next(failure, true, true, false))
        repeat(5) { assertEquals(RecoveryStep.STOP, budget.next(failure, true, true, false)) }
        assertEquals(RecoveryStep.RECONNECT, RecoveryBudget().next(failure, true, true, false))
    }

    @Test
    fun onlyOneAlternativeAndOneSlowStartInTheSameSession() {
        val budget = RecoveryBudget()
        val failure = R.string.live_rtsp_no_frame
        assertEquals(RecoveryStep.PROFILE, budget.next(failure, false, true, false))
        assertEquals(RecoveryStep.COMPATIBILITY, budget.next(failure, false, true, false))
        assertEquals(RecoveryStep.STOP, budget.next(failure, false, true, true))
        assertEquals(RecoveryStep.STOP, RecoveryBudget().next(R.string.live_rtsp_404, false, false, false))
        assertEquals(RecoveryStep.STOP, RecoveryBudget().next(failure, false, false, true))
    }

    @Test
    fun selectsSmallH264FromSameSourceOnlyAndRejectsChangedSource() {
        val main = Profile("main", "main", "H265", 2688, 1512, "", "one")
        val small = Profile("small", "low", "H264", 640, 360, "", "one")
        val large = Profile("large", "hd", "H264", 1920, 1080, "", "one")
        val other = Profile("other", "tiny", "H264", 320, 240, "", "two")
        val options = listOf(main, other, large, small)
        assertSame(small, alternateProfile(options, anchor, anchor, "one"))
        assertSame(main, alternateProfile(listOf(main, other), anchor, anchor, "one"))
        assertThrows(IOException::class.java) { alternateProfile(options, anchor, anchor, "two") }
    }
}
