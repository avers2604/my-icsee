package myicsee.app.camera

import myicsee.app.camera.OnvifMediaCodec.Preset
import myicsee.app.camera.OnvifMediaCodec.Profile
import org.junit.Assert.*
import org.junit.Test

class PtzPlan28Test {
    @Test
    fun onlyObservedStopsEnableMotionBindingsAndAStaticRoleCannotReceiveGestures() {
        for (role in PtzViewRole.entries) {
            assertFalse(role.allowed(false, true, true))
            assertFalse(role.allowed(true, false, true))
            assertEquals(role == PtzViewRole.OVERVIEW, role.allowed(true, true, false))
            assertTrue(role.allowed(true, true, true))
            assertEquals(role, PtzViewRole.restore(role.name))
        }
        assertFalse(PtzViewRole.OVERVIEW.region.contains(30f, 20f, 80, 40))
        assertTrue(PtzViewRole.BOTTOM.region.contains(30f, 20f, 80, 40))
        assertFalse(PtzViewRole.TOP.region.contains(30f, 20f, 80, 40))
        assertNull(PtzViewRole.restore("legacy"))
    }

    @Test
    fun rolesAreIndependentAcrossChannelsAndPorts() {
        val key = PtzViewRole.key("camera:100", 1)
        assertFalse(key.contains("camera:100"))
        assertNotEquals(key, PtzViewRole.key("camera:200", 1))
        assertNotEquals(key, PtzViewRole.key("camera:100", 0))
    }

    @Test
    fun patrolUsesTapOrderAndIgnoresOutOfRangeIndices() {
        val route = PtzRoute(16)
        intArrayOf(-1, 16, 14, 14).forEach { route.select(it, true) }
        assertNull(route.route())
        intArrayOf(2, 1, 0).forEach { route.select(it, true) }
        val original = route.route()
        assertArrayEquals(intArrayOf(14, 2, 1, 0), original)
        route.select(15, true)
        assertNull(route.route())
        route.select(2, false)
        assertArrayEquals(intArrayOf(14, 1, 0, 15), route.route())
        assertArrayEquals(intArrayOf(14, 2, 1, 0), original)
    }

    @Test
    fun timerNeverReplaysAndCannotRecoverFromLostFocusOrDelayedTicks() {
        val timer = PtzReturn(100, 15)
        assertEquals(15, timer.left(100))
        assertEquals(1, timer.left(15_099))
        assertTrue(timer.take(15_100, true))
        assertFalse(timer.take(15_101, true))
        assertFalse(timer.fresh(23_101))
        assertFalse(PtzReturn(0, 30).take(31_001, true))
        assertFalse(PtzReturn(0, 60).take(59_999, true))
        val background = PtzReturn(0, 15)
        assertFalse(background.take(15_000, false))
        assertFalse(background.take(15_001, true))
    }

    @Test
    fun renamedReassignedOrAmbiguousPresetCancelsRecall() {
        val point = Preset("4", "Yard")
        assertTrue(PtzRoute.samePreset(point, listOf(Preset("4", "Yard"))))
        assertFalse(PtzRoute.samePreset(point, listOf(Preset("4", "Door"))))
        assertFalse(PtzRoute.samePreset(point, listOf(Preset("3", "Yard"))))
        assertFalse(PtzRoute.samePreset(point, listOf(point, point)))
        assertFalse(PtzRoute.samePreset(point, emptyList()))
    }

    @Test
    fun twoViewsNeedTwoDistinctSourcesAndAnUnambiguousMotor() {
        fun profile(id: String, source: String, ptz: String) = Profile(id, "", "H264", 640, 480, ptz, source)
        val selected = profile("p", "camera1", "m")
        val fixed = profile("f", "camera2", "")
        fun accepts(vararg other: Profile) = PtzPairBinding.unambiguous(listOf(selected, *other), selected)
        assertTrue(accepts(fixed))
        assertTrue(accepts(fixed, profile("p2", "camera1", "m")))
        assertFalse(accepts(profile("p2", "camera1", "m")))
        assertFalse(accepts(profile("f2", "camera2", "m")))
        assertFalse(accepts(fixed, profile("p2", "camera1", "x")))
        assertFalse(accepts(fixed, profile("x", "", "")))
        assertFalse(PtzPairBinding.unambiguous(listOf(fixed, selected), fixed))
    }
}
