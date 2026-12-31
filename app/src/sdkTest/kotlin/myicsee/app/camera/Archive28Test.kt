package myicsee.app.camera

import com.lib.sdk.struct.H264_DVR_FILE_DATA
import com.lib.sdk.struct.SDK_SYSTEM_TIME
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Archive28Test {
    private val midnight = LocalDateTime.of(2026, 12, 31, 0, 0)
    private fun at(offset: Int) = midnight.plusSeconds(offset.toLong())
    private fun stamp(second: Int) = SDK_SYSTEM_TIME().apply {
        val date = at(second)
        st_0_year = date.year
        st_1_month = date.monthValue
        st_2_day = date.dayOfMonth
        st_4_hour = date.hour
        st_5_minute = date.minute
        st_6_second = date.second
    }
    private fun file(channel: Int, start: Int, end: Int) = H264_DVR_FILE_DATA().apply {
        st_0_ch = channel
        st_3_beginTime = stamp(start)
        st_4_endTime = stamp(end)
    }

    @Test fun dayIsBoundedByMidnightAndChannel() {
        val files = listOf(file(0, -5, 6), file(0, 86320, 86460), file(1, 200, 400), file(0, 86400, 86410))
        val ranges = SdkMediaRange.within(files, 0, midnight, true)
        val day = SdkArchiveHour(at(86380), ranges, true)
        assertEquals(2, day.intervals.size)
        assertEquals(86380, day.initial)
        assertEquals(SdkMediaRange(midnight, at(6)), day.selected(0, true))
        assertEquals(SdkMediaRange(at(86399), at(86400)), day.selected(86399, true))
        assertNull(day.selected(86400, false))
        assertNull(day.selected(250, false))
        assertEquals(86400, day.second(at(86400)))
        assertFalse(day.stillAvailable(SdkMediaRange(at(86350), at(86401))))
    }

    @Test fun zoomPreservesTimeAndPagingCannotWrap() {
        for (total in listOf(3600, 86400)) {
            for (time in listOf(0, 1, total / 2, total - 2, total - 1)) {
                val scale = ArchiveScale(total, time)
                for (span in listOf(3600, 600, 60, total)) {
                    scale.center(span)
                    assertEquals(time, scale.cursor)
                    assertTrue(scale.start >= 0 && scale.start + span <= total)
                    assertTrue(scale.relative in 0 until span)
                }
                scale.center(600)
                repeat(160) { scale.move(1) }
                assertEquals(total, scale.start + scale.span)
                scale.select(0)
                assertEquals(0, scale.start)
                scale.move(-1)
                assertEquals(0, scale.cursor)
            }
        }
    }

    @Test fun clippingKeepsOnlyTheExplicitWindow() {
        val file = SdkMediaRange(at(40), at(380))
        val clip = ArchiveExcerpt(file, at(50), at(350))
        assertEquals(10_000_000L, clip.startUs)
        assertTrue(clip.contains(clip.startUs))
        assertFalse(clip.contains(clip.endUs))
        assertFailsWith<IllegalArgumentException> { ArchiveExcerpt(file, at(40), at(341)) }
        assertFailsWith<IllegalArgumentException> { ArchiveExcerpt(file, at(38), at(50)) }
        assertFailsWith<IllegalArgumentException> { ArchiveExcerpt(file, at(380), at(381)) }
        assertFailsWith<IllegalArgumentException> { ArchiveExcerpt(file, at(45), at(45)) }
    }
}
