package myicsee.app

import kotlin.test.Test
import kotlin.test.assertEquals
import myicsee.app.camera.SavedCamera
import myicsee.app.camera.WallSource
import myicsee.app.camera.selectedWallPair
import myicsee.app.camera.wallChoices
import myicsee.app.camera.wallPair

class Home21Test {
    private val first = SavedCamera("a", "Hall", "192.168.10.1", false)
    private val second = SavedCamera("b", "Yard", "192.168.10.2", true)
    private val third = SavedCamera("c", "Kitchen", "192.168.10.3", false)
    private val cameras = listOf(first, second, third)
    private val choices = wallChoices(cameras)

    @Test
    fun onlyThePinMovesAndMissingProfilesHaveNoEffect() {
        assertEquals(listOf(third, first, second), orderCameras(cameras, third.id))
        assertEquals(listOf(first, second, third), cameras)
        assertEquals(cameras, orderCameras(cameras, "removed"))
        assertEquals(cameras, orderCameras(cameras, null))
        val locked = cameras + second.copy(id = "x", name = null, host = null)
        assertEquals(locked, orderCameras(locked, "x"))
    }

    @Test
    fun togetherKeepsTheSelectedLensAndOrder() {
        val pair = selectedWallPair(choices, arrayOf("b", "a"), intArrayOf(1, 0))
        assertEquals(listOf(WallSource(second, 1), WallSource(first, 0)), pair)
    }

    @Test
    fun staleOrDuplicateSelectionsRevertToTwoDistinctCameras() {
        val fallback = wallPair(choices)
        assertEquals(fallback, selectedWallPair(choices, arrayOf("b", "b"), intArrayOf(1, 0)))
        assertEquals(fallback, selectedWallPair(choices, arrayOf("b", "c"), intArrayOf(0, 1)))
        assertEquals(fallback, selectedWallPair(choices, arrayOf("b", "x"), intArrayOf(1, 0)))
        assertEquals(fallback, selectedWallPair(choices, arrayOf("c", "b"), intArrayOf(0)))
        assertEquals(emptyList(), selectedWallPair(wallChoices(listOf(second)), null, null))
    }

    @Test
    fun errorMessagesDistinguishRoutePermissionsAndStreamFormat() {
        assertEquals(R.string.home21_route, recoveryHint(R.string.home_vpn_lost))
        assertEquals(R.string.home21_auth, recoveryHint(R.string.live_rtsp_401))
        assertEquals(R.string.home21_format, recoveryHint(R.string.live_rtsp_404))
        assertEquals(R.string.home21_locked, recoveryHint(R.string.unreadable))
        assertEquals(R.string.home21_lost, recoveryHint(R.string.live_rtsp_timeout))
    }
}
