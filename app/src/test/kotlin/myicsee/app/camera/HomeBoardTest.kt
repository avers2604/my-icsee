package myicsee.app.camera

import myicsee.app.R
import org.junit.Assert.*
import org.junit.Test

class HomeBoardTest {
    private val a = SavedCamera("a", "Hall", "192.168.10.1", true)
    private val b = SavedCamera("b", "Entry", "192.168.10.2", false)
    private val c = SavedCamera("c", "Kitchen", "192.168.10.3", false)
    private fun row(camera: SavedCamera, pixels: Int = 200) = HomeVisibility(camera.id, pixels, 200)

    @Test
    fun startsOneAndTwoWithoutAnExplicitPair() {
        assertTrue(homeSources(listOf(a), emptyList(), emptyMap()).isEmpty())
        assertEquals(listOf(WallSource(a, 0)), homeSources(listOf(a), listOf(row(a)), emptyMap()))
        assertEquals(listOf(WallSource(a, 1), WallSource(b, 0)),
            homeSources(listOf(a, b), listOf(row(a), row(b)), mapOf("a" to 1, "b" to 1)))
    }

    @Test
    fun prioritisesVisibleDifferentCamerasWithoutStartingPrefetchOrDuplicates() {
        val alias = a.copy(id = "alt")
        val missing = a.copy(id = "bad", name = null)
        val rows = listOf(row(a, 25), row(b), row(c), row(missing))
        val records = listOf(a, alias, missing, b, c)
        assertEquals(listOf(b, c), homeSources(records, rows, emptyMap()).map { it.camera })
        assertEquals(listOf(a, b), homeSources(records, records.map { row(it) }, emptyMap()).map { it.camera })
        assertEquals(listOf(c), homeSources(records, listOf(row(a, 0), row(b), row(c)), emptyMap(), "b").map { it.camera })
    }

    @Test
    fun stackedAndRegularStreamsFitInSameView() {
        val heights = homeHeights(340f, 495f, listOf(2304.0 / 2592, 16.0 / 9))
        assertEquals(330f, heights[0], .01f)
        assertEquals(165f, heights[1], .01f)
        assertEquals(382.5f, homeHeights(340f, 700f, listOf(8.0 / 9)).single(), .01f)
        assertEquals(191.25f, homeHeights(340f, 600f, listOf(null)).single(), .01f)
    }

    @Test
    fun authFailureSurvivesReorderAndLensChangesUntilDirectRetry() {
        val refused = HomeRefusals()
        val first = WallSource(a, 0)
        val other = WallSource(b, 0)
        for (error in listOf(R.string.live_rtsp_401, R.string.live_rtsp_403,
            R.string.live_rtsp_auth_format, R.string.camera_preview_credentials)) {
            refused.note(first, error)
            refused.retain(listOf(b, a))
            assertEquals(error, refused.reason(first.copy(lens = 1)))
            assertEquals(error, refused.reason(WallSource(a.copy(id = "alias"), 0)))
            assertNull(refused.reason(other))
            refused.retry(first)
            assertNull(refused.reason(first))
        }
        refused.note(other, R.string.live_rtsp_timeout)
        assertNull(refused.reason(other))
        refused.note(first, R.string.live_rtsp_401)
        refused.retain(listOf(b))
        assertNull(refused.reason(first))
    }
}
