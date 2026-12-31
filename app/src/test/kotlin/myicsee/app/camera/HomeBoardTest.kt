package myicsee.app.camera

import myicsee.app.R
import org.junit.Assert.*
import org.junit.Test

class HomeBoardTest {
    private val a = SavedCamera("a", "Hall", "192.168.10.1", true)
    private val b = SavedCamera("b", "Entry", "192.168.10.2", false)
    private val c = SavedCamera("c", "Kitchen", "192.168.10.3", false)
    private data class HomeVisibility(val id: String, val pixels: Int, val height: Int)

    private fun homeSources(
        records: List<SavedCamera>,
        visible: List<HomeVisibility>,
        lenses: Map<String, Int>,
        editing: String? = null,
    ) = HomeCandidates(records).select(visible, lenses, editing, { homeRowKey(it.id) }) {
        if (it.height > 0) it.pixels.toDouble() / it.height else 0.0
    }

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
    fun indexedSelectionMatchesStableSortAcrossScrollAndLensChanges() {
        val records = listOf(a, b, c, a.copy(id = "alias"), b.copy(id = "unreadable", name = null))
        val byId = records.associateBy { it.id }
        val candidates = HomeCandidates(records)
        val random = kotlin.random.Random(27)
        repeat(500) { frame ->
            val rows = (records.map { it.id } + "old").shuffled(random).map {
                HomeVisibility(it, random.nextInt(-1, 5), random.nextInt(0, 5))
            }
            val lenses = mapOf(a.id to frame % 2, b.id to 1)
            val editing = if (frame % 3 == 0) c.id else null
            val expected = rows.filter { it.height > 0 && it.pixels > 0 }
                .sortedByDescending { it.pixels.toDouble() / it.height }
                .mapNotNull { byId[it.id] }
                .filter { it.id != editing && !it.name.isNullOrBlank() && !it.host.isNullOrBlank() }
                .distinctBy { it.host }.take(2)
                .map { WallSource(it, if (it.dualLens && lenses[it.id] == 1) 1 else 0) }
            val selected = candidates.select(rows, lenses, editing, { homeRowKey(it.id) }) {
                if (it.height > 0) it.pixels.toDouble() / it.height else 0.0
            }
            assertEquals(expected, selected)
        }
    }

    @Test
    fun selectingRowsDoesNotRebuildTheRecordIndex() {
        var reads = 0
        val records = object : AbstractList<SavedCamera>() {
            override val size = 8
            override fun get(index: Int): SavedCamera {
                reads++
                return a.copy(id = index.toString(), host = "camera-$index")
            }
        }
        val index = HomeCandidates(records)
        val keys = listOf(0, "heading", homeRowKey("4"), homeRowKey("5"))
        repeat(60) {
            val result = index.select(keys, emptyMap(), null, { it }) { 1.0 }
            assertEquals(listOf("4", "5"), result.map { it.camera.id })
        }
        assertEquals(8, reads)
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
