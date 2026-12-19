package myicsee.app.camera

import org.json.JSONArray
import org.json.JSONObject
import java.time.DateTimeException
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Collections
import java.util.Locale

private const val CLOCK_LENGTH = 19
private const val DATE_LENGTH = 10
private const val KIB_BYTES = 1024L
private const val HEX_RADIX = 16
private const val MAX_PATH = 4096
private const val MAX_RECORDING_SECONDS = 172800L
private const val EMPTY_DAY = 109
private const val NO_FILES = 119
private const val OK = 100
private const val COMPLETE = 110
private const val INCOMPLETE = 111
private const val EXPECTED_REPLIES = 4
private const val FULL_PAGE = 64
private const val MAX_RECORDINGS = 256

/** Camera-local recording metadata; no filesystem access, download or deletion. */
internal class DvripArchiveCatalog(
    private val day: LocalDate,
) {
    class Entry(
        @JvmField val name: String,
        @JvmField val codec: String,
        @JvmField val begin: LocalDateTime,
        @JvmField val end: LocalDateTime,
        @JvmField val bytes: Long?,
    ) {
        fun overlaps(date: LocalDate): Boolean = begin < date.plusDays(1).atStartOfDay() && end > date.atStartOfDay()
    }

    private val records = linkedMapOf<Triple<String, LocalDateTime, LocalDateTime>, Entry>()
    private var incompletePage = false
    private var pages = 0

    fun incomplete() {
        incompletePage = true
    }

    fun accept(
        reply: JSONObject,
        queried: LocalDate,
        codec: String,
    ) {
        pages++
        val result = reply.optInt("Ret", -1)
        when (result) {
            EMPTY_DAY, NO_FILES -> Unit
            OK, COMPLETE, INCOMPLETE -> {
                val rows = reply.optJSONArray("OPFileQuery") ?: reply.optJSONArray("FileList")
                if (rows == null || result == INCOMPLETE || rows.length() >= FULL_PAGE) incomplete()
                if (rows != null) process(rows, queried, codec)
            }
            else -> incomplete()
        }
    }

    private fun process(
        rows: JSONArray,
        queried: LocalDate,
        codec: String,
    ) {
        for (index in 0 until minOf(rows.length(), MAX_RECORDINGS)) {
            val entry = rows.optJSONObject(index)?.let { decode(it, codec) }
            if (entry == null || !entry.overlaps(queried)) {
                incomplete()
            } else if (entry.overlaps(day) && !add(entry)) {
                incomplete()
                break
            }
        }
    }

    private fun add(entry: Entry): Boolean {
        val key = Triple(entry.name, entry.begin, entry.end)
        if (key !in records && records.size >= MAX_RECORDINGS) return false
        records.putIfAbsent(key, entry)
        return true
    }

    private fun decode(
        row: JSONObject,
        codec: String,
    ): Entry? {
        val path = row.opt("FileName") as? String ?: return null
        if (path.isBlank() || path.length > MAX_PATH || path.any(Char::isISOControl)) return null
        if (".." in path.split('/', '\\')) return null
        val begin = (row.opt("BeginTime") as? String)?.let(::cameraTime) ?: return null
        val end = (row.opt("EndTime") as? String)?.let(::cameraTime) ?: return null
        if (end <= begin || Duration.between(begin, end).seconds > MAX_RECORDING_SECONDS) return null
        return Entry(path, codec, begin, end, bytes(row.opt("FileLength")))
    }

    fun partial(): Boolean = incompletePage || pages != EXPECTED_REPLIES

    fun entries(): List<Entry> =
        Collections.unmodifiableList(records.values.sortedWith(compareBy(Entry::begin, Entry::end)))

    companion object {
        private val time =
            DateTimeFormatter
                .ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT)
                .withResolverStyle(ResolverStyle.STRICT)

        @JvmStatic
        fun wireTime(value: LocalDateTime): String = value.format(time)

        @JvmStatic
        fun cameraTime(value: String): LocalDateTime? =
            try {
                if (value.length == CLOCK_LENGTH && value.endsWith(" 24:00:00")) {
                    LocalDate.parse(value.substring(0, DATE_LENGTH)).plusDays(1).atStartOfDay()
                } else {
                    LocalDateTime.parse(value, time)
                }
            } catch (_: DateTimeException) {
                null
            }

        @JvmStatic
        fun bytes(raw: Any?): Long? {
            if (raw !is String && raw !is Int && raw !is Long) return null
            val text = raw.toString().trim { it <= ' ' }
            val kib =
                if (text.startsWith(
                        "0x",
                        true,
                    )
                ) {
                    text.substring(2).toLongOrNull(HEX_RADIX)
                } else {
                    text.toLongOrNull()
                }
            return kib?.takeIf { it in 0..Long.MAX_VALUE / KIB_BYTES }?.times(KIB_BYTES)
        }
    }
}
