package myicsee.app.camera

import com.lib.sdk.struct.H264_DVR_FILE_DATA
import com.lib.sdk.struct.SDK_SYSTEM_TIME
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale

/** Work in the camera's displayed clock. Do not shift these wall times through the phone time zone. */
internal data class SdkMediaRange(val from: LocalDateTime, val to: LocalDateTime) {
    init { require(to > from) }

    fun label(): String = "${from.format(clock)} – ${to.format(clock)}"

    companion object {
        private val clock = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)

        fun at(day: LocalDateTime): Calendar = GregorianCalendar().apply {
            clear()
            set(day.year, day.monthValue - 1, day.dayOfMonth, day.hour, day.minute, day.second)
        }

        private fun SDK_SYSTEM_TIME.local() = LocalDateTime.of(
            st_0_year, st_1_month, st_2_day, st_4_hour, st_5_minute, st_6_second,
        )

        fun original(item: H264_DVR_FILE_DATA, channel: Int): SdkMediaRange? {
            if (item.st_0_ch != channel) return null
            return runCatching {
                SdkMediaRange(item.st_3_beginTime.local(), item.st_4_endTime.local())
            }.getOrNull()
        }

        fun withinHour(
            files: List<*>,
            channel: Int,
            minute: LocalDateTime,
        ): List<SdkMediaRange> = within(files, channel, minute, false)

        fun within(files: List<*>, channel: Int, minute: LocalDateTime, day: Boolean): List<SdkMediaRange> {
            val first = if (day) minute.toLocalDate().atStartOfDay() else minute.withMinute(0).withSecond(0).withNano(0)
            val last = first.plusHours(if (day) 24L else 1L)
            return files.asSequence().take(2048).filterIsInstance<H264_DVR_FILE_DATA>()
                .mapNotNull { original(it, channel) }
                .mapNotNull { item ->
                    val from = maxOf(item.from, first)
                    val to = minOf(item.to, last)
                    if (to <= from) null else SdkMediaRange(if (minute > from && minute < to) minute else from, to)
                }.distinct().sortedWith(compareBy({ it.from < minute }, { it.from })).toList()
        }
    }
}
