package myicsee.app.camera

import myicsee.app.R
import myicsee.app.camera.OnvifMediaCodec.Profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class StreamRecoveryTest {
    @Test
    fun timeoutsAreNotAnEncoderVerdict() {
        for (error in listOf(R.string.live_rtsp_timeout, R.string.live_rtsp_first_timeout)) {
            val startup = RecoveryBudget()
            assertEquals(RecoveryStep.COMPATIBILITY, startup.next(error, false, true, false))
            assertEquals(RecoveryStep.STOP, startup.next(R.string.live_rtsp_long_timeout, false, true, true))
            val running = RecoveryBudget()
            assertEquals(RecoveryStep.RECONNECT, running.next(error, true, true, false))
            assertEquals(RecoveryStep.COMPATIBILITY, running.next(error, true, true, false))
            assertEquals(RecoveryStep.STOP, running.next(error, true, true, true))
            assertFalse(RecoveryBudget.formatIssue(error))
        }
        assertFalse(RecoveryBudget.formatIssue(R.string.live_rtsp_no_frame))
        assertTrue(RecoveryBudget.formatIssue(R.string.live_rtsp_hevc))
        assertTrue(RecoveryBudget.formatIssue(R.string.live_rtsp_sdp))
    }

    @Test
    fun tileRetriesAreBoundedPerTileAcrossChangingFailureTypes() {
        val hall = TileRecovery()
        val entry = TileRecovery()
        assertEquals(TileAttempt(1_400, false, false), hall.next(R.string.live_rtsp_socket, true, false))
        assertEquals(TileAttempt(3_500, false, true), hall.next(R.string.live_rtsp_stalled, true, false))
        repeat(5) { assertNull(hall.next(R.string.live_rtsp_timeout, true, false)) }
        assertEquals(TileAttempt(1_400, false, false), entry.next(R.string.live_rtsp_socket, true, false))
        hall.reset()
        assertEquals(TileAttempt(1_400, false, true), hall.next(R.string.live_rtsp_first_timeout, true, false))
    }

    @Test
    fun noAutomaticRequestsOnRejectedAccessUnknownErrorsOrChangedNetworks() {
        for (error in listOf(
            R.string.live_rtsp_401,
            R.string.live_rtsp_403,
            R.string.live_rtsp_auth_format,
            R.string.live_rtsp_rejected,
            R.string.camera_preview_credentials,
            R.string.camera_preview_network,
            R.string.home_vpn_lost,
            R.string.route_lost,
            R.string.stream_light_denied,
            R.string.live_rtsp_error,
            R.string.live_decoder_busy,
        )) {
            assertNull(TileRecovery().next(error, true, false))
            assertNull(TileRecovery().next(error, true, true))
        }
        assertNull(TileRecovery().next(R.string.live_rtsp_timeout, false, true))
        assertNull(TileRecovery().next(R.string.live_rtsp_hevc, true, false))
        assertEquals(TileAttempt(1_400, true, false), TileRecovery().next(R.string.live_rtsp_hevc, true, true))
    }

    @Test
    fun staleFrameWhileReadyTriggersOnlyWhenPlaybackIsExpected() {
        val watch = FrameWatchdog()
        assertFalse(watch.stale(5_000, 4_900, true, 12_000))
        assertFalse(watch.stale(16_999, 4_900, true, 12_000))
        assertTrue(watch.stale(17_000, 4_900, true, 12_000))
        assertFalse(watch.stale(18_000, 17_950, true, 12_000))
        assertFalse(watch.stale(78_000, 17_950, false, 12_000))
        assertFalse(watch.stale(120_000, 17_950, true, 12_000))
        assertFalse(watch.stale(130_000, 17_950, true, 12_000))
        assertTrue(watch.stale(132_000, 17_950, true, 12_000))
    }

    @Test
    fun oneEarlyOrStaleFrameCannotResetRetriesOrCommitProfile() {
        assertFalse(steadyVideo(20_000, -1, 28_000))
        assertFalse(steadyVideo(20_000, 20_100, 28_000))
        assertFalse(steadyVideo(20_000, 27_000, 27_999))
        assertFalse(steadyVideo(20_000, 29_000, 28_000))
        assertTrue(steadyVideo(20_000, 27_900, 28_000))
    }

    @Test
    fun lowerResolutionOnlyForTheSameUniqueSource() {
        val main = Profile("main", "hd", "H265", 2688, 1512, "", "one")
        val small = Profile("low", "sd", "H264", 640, 360, "", "one")
        val other = Profile("other", "other", "H264", 320, 240, "", "two")
        val ambiguous = Profile("low", "duplicate", "H264", 320, 240, "", "two")
        val unknown = Profile("bad", "?", "H264", 0, 0, "", "one")
        val options = listOf(main, small, other)
        assertSame(small, smallerProfile(options, "main", "one"))
        assertNull(smallerProfile(options, "low", "one"))
        assertNull(smallerProfile(options + ambiguous, "main", "one"))
        assertNull(smallerProfile(options + unknown, "bad", "one"))
        assertThrows(IOException::class.java) { smallerProfile(options, "main", "two") }
        assertThrows(IOException::class.java) { smallerProfile(options + main, "main", "one") }
    }

    @Test
    fun alternateTileUrlCannotChangeHostPortLensOrSavedRecord() {
        val host = "192.168.10.4"
        val owner = checkNotNull(
            CameraProfile.of(CameraProfile.newId(), "Hall", "rtsp://$host/1", "demo", "test")
                ?.withOnvif("http://$host:8899/onvif/device_service", "main")
                ?.withSecondLens("one", "two", "rtsp://$host/3", "extra"),
        )
        val light = checkNotNull(tileProfile(owner, 0, "low", "rtsp://$host/2"))
        assertEquals(owner.id, light.id)
        assertEquals(owner.user, light.user)
        assertEquals("rtsp://$host/1", owner.endpoint)
        assertEquals("rtsp://$host/3", owner.secondEndpoint)
        assertNull(tileProfile(owner, 0, "low", "rtsp://192.168.10.5/2"))
        assertNull(tileProfile(owner, 0, "low", "rtsp://$host:7554/2"))
        assertNull(tileProfile(owner, 0, "low", "rtsp://$host:554/1"))
        assertNull(tileProfile(owner, 0, "low", "rtsp://$host:554/3"))
        assertNull(tileProfile(owner, 1, "low", "rtsp://$host:554/1"))
        assertEquals("rtsp://$host/4", tileProfile(owner, 1, "low", "rtsp://$host/4")?.endpoint)
    }

    @Test
    fun notificationsAreLensSpecificButLoginRefusalsFollowHost() {
        assertNotEquals(lossTag("hall", 0), lossTag("hall", 1))
        assertNotEquals(lossTag("hall", 0), lossTag("entry", 0))
        val denied = HomeRefusals()
        val hall = WallSource(SavedCamera("hall", "Hall", "192.168.10.4", true), 1)
        denied.note(hall, R.string.stream_light_denied)
        assertEquals(R.string.stream_light_denied, denied.reason(hall.copy(lens = 0)))
        denied.retry(hall)
        assertNull(denied.reason(hall))
    }
}
