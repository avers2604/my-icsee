package myicsee.app.camera

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DvripArchiveInputTest {
    private val day = LocalDate.of(2026, 1, 2)

    private fun row(
        path: String,
        begin: String = "2026-01-02 00:01:00",
        end: String = "2026-01-02 00:02:00",
    ): JSONObject =
        JSONObject()
            .put("FileName", path)
            .put("BeginTime", begin)
            .put("EndTime", end)
            .put("FileLength", "0X20")

    private fun catalog(rows: JSONArray): DvripArchiveCatalog {
        val page = JSONObject().put("Ret", 110).put("FileList", rows)
        val empty = JSONObject().put("Ret", 119)
        return DvripArchiveCatalog(day).apply {
            accept(page, day, "h265")
            accept(empty, day, "h264")
            accept(empty, day.minusDays(1), "h264")
            accept(empty, day.minusDays(1), "h265")
        }
    }

    @Test
    fun aDuplicateKeepsTheOriginalSizeAndDoesNotMaskOtherClips() {
        val rows =
            JSONArray()
                .put(row("second"))
                .put(row("second").put("FileLength", 5))
                .put(row("first", "2026-01-01 23:59:50"))
        val result = catalog(rows)
        assertFalse(result.partial())
        assertEquals(listOf("first", "second"), result.entries().map { it.name })
        assertEquals(32768L, result.entries().last().bytes)
    }

    @Test
    fun partialReportExcludesInvalidPathsTimesAndUnrelatedDays() {
        val rows =
            JSONArray()
                .put(row("/sd/../other"))
                .put(row("sd\\..\\other"))
                .put(row("bad\nname"))
                .put(row("wrong day", "2026-01-01 22:00:00", "2026-01-01 24:00:00"))
                .put(row("long", end = "2026-01-04 00:01:01"))
                .put(row("invalid").put("BeginTime", true))
                .put(row("ok").put("FileLength", 1.5))
        val result = catalog(rows)
        assertTrue(result.partial())
        assertEquals("ok", result.entries().single().name)
        assertNull(result.entries().single().bytes)
    }

    @Test
    fun sizeCannotWrapAndOneResponseRemainsBounded() {
        assertNull(DvripArchiveCatalog.bytes(Long.MAX_VALUE / 1024 + 1))
        assertNull(DvripArchiveCatalog.bytes("-1"))
        val rows = JSONArray()
        repeat(300) { rows.put(row("clip$it")) }
        val result = catalog(rows)
        assertTrue(result.partial())
        assertEquals(256, result.entries().size)
    }
}
