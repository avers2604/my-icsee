package myicsee.app.camera

import myicsee.app.R
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TileHandoff22Test {
    @Test
    fun onlyLostRouteSignalsCanPreemptTheNetworkCallback() {
        val gate = TileHandoff()
        assertTrue(gate.routeError(R.string.camera_preview_network))
        assertTrue(gate.routeError(R.string.home_vpn_lost))
        for (error in listOf(R.string.live_rtsp_401, R.string.live_rtsp_403,
            R.string.live_rtsp_auth_format, R.string.camera_preview_credentials,
            R.string.stream_light_denied, R.string.live_decode_failed)) {
            assertFalse(gate.routeError(error))
        }
    }

    @Test
    fun returningFromTheWallDoesNotRepeatAnAccessFailure() {
        val camera = SavedCamera("one", "Hall", "192.168.10.1", true)
        val wall = WallSource(camera, 1)
        val home = WallSource(camera, 0)
        try {
            HomeRefusals.session.note(wall, R.string.live_rtsp_403)
            HomeRefusals.session.retain(listOf(camera))
            assertEquals(R.string.live_rtsp_403, HomeRefusals.session.reason(home))
            HomeRefusals.session.retry(wall)
            assertNull(HomeRefusals.session.reason(home))
        } finally {
            HomeRefusals.session.retry(wall)
        }
    }

    @Test
    fun onlyAPlayingVisibleSourceCanMoveOnce() {
        val gate = TileHandoff()
        assertFalse(gate.take(rendered = false, automatic = true, resumed = true, approved = true))
        assertFalse(gate.take(rendered = true, automatic = false, resumed = true, approved = true))
        assertFalse(gate.take(rendered = true, automatic = true, resumed = false, approved = true))
        assertFalse(gate.take(rendered = true, automatic = true, resumed = true, approved = false))
        assertTrue(gate.take(true, true, true, true))
        assertFalse(gate.take(true, true, true, true))
    }

    @Test
    fun independentDecodersAndStabilityReset() {
        val a = TileHandoff()
        val b = TileHandoff()
        assertTrue(a.take(true, true, true, true))
        assertTrue(b.take(true, true, true, true))
        a.reset()
        assertTrue(a.take(true, true, true, true))
        assertFalse(b.take(true, true, true, true))
    }
}
