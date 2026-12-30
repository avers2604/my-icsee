package myicsee.app.camera

import com.lib.sdk.struct.H264_DVR_FILE_DATA
import com.lib.sdk.struct.SDK_SYSTEM_TIME
import java.time.LocalDateTime
import java.util.Calendar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SdkMediaRangeTest {
    @Test
    fun microphoneNeedsAllFourConditionsToRemainOpen() {
        for (mask in 0..15) {
            assertEquals(
                mask == 15,
                SdkMedia.allowMicrophone(mask and 1 != 0, mask and 2 != 0, mask and 4 != 0, mask and 8 != 0),
            )
        }
    }

    @Test
    fun downloadCompletionCannotMatchAStaleSequenceOnAReusedHandle() {
        assertTrue(SdkMediaFiles.matchesDownload(500, 7, 500, null))
        assertTrue(SdkMediaFiles.matchesDownload(500, 7, 0, 7))
        assertTrue(!SdkMediaFiles.matchesDownload(500, 7, 498, 7))
        assertTrue(!SdkMediaFiles.matchesDownload(500, 7, 0, 9))
        assertTrue(!SdkMediaFiles.matchesDownload(500, 0, 0, 0))
    }

    private val point = LocalDateTime.of(2026, 12, 31, 23, 45)
    private fun time(value: LocalDateTime) = SDK_SYSTEM_TIME().apply {
        st_0_year = value.year
        st_1_month = value.monthValue
        st_2_day = value.dayOfMonth
        st_4_hour = value.hour
        st_5_minute = value.minute
        st_6_second = value.second
    }

    private fun file(start: Int, end: Int, channel: Int = 0) = H264_DVR_FILE_DATA().apply {
        st_0_ch = channel
        st_3_beginTime = time(point.plusMinutes(start.toLong()))
        st_4_endTime = time(point.plusMinutes(end.toLong()))
    }

    @Test
    fun filtersOtherChannelsAndUntrustedOrInvalidRecords() {
        val invalid = file(0, 5).apply { st_4_endTime.st_1_month = 14 }
        val files = listOf(null, "unrelated", invalid, file(0, 1, 1), file(4, 2), file(0, 0), file(-60, -45), file(15, 20))
        assertTrue(SdkMediaRange.withinHour(files, 0, point).isEmpty())
    }

    @Test
    fun startsAtRequestedMinuteAndClipsAtHourBoundary() {
        val clips = SdkMediaRange.withinHour(listOf(file(-1, 23), file(-1, 23)), 0, point)
        assertEquals(SdkMediaRange(point, point.plusMinutes(15)), clips.single())
        assertEquals("23:45:00 – 00:00:00", clips.single().label())
    }

    @Test
    fun earlierSegmentsRemainSelectableAndDoNotDisplaceRequestedMinute() {
        val clips = SdkMediaRange.withinHour(listOf(file(-90, -10), file(-8, 4), file(6, 8)), 0, point)
        assertEquals(listOf(point, point.plusMinutes(6), point.withMinute(0)), clips.map { it.from })
        assertEquals("23:00:00 – 23:35:00", clips.last().label())
    }

    @Test
    fun sdkCalendarUsesZeroBasedMonthAndNoInheritedSecondOrMillisecond() {
        val at = SdkMediaRange.at(point)
        assertEquals(2026, at[Calendar.YEAR])
        assertEquals(Calendar.DECEMBER, at[Calendar.MONTH])
        assertEquals(31, at[Calendar.DAY_OF_MONTH])
        assertEquals(23, at[Calendar.HOUR_OF_DAY])
        assertEquals(45, at[Calendar.MINUTE])
        assertEquals(0, at[Calendar.SECOND])
        assertEquals(0, at[Calendar.MILLISECOND])
    }
}
