package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Message
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import com.lib.MsgContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myicsee.app.R
import myicsee.core.AlarmEvent
import myicsee.core.AlarmHistory
import myicsee.core.AlarmKind
import myicsee.core.ObservationPolicy
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date

/** DVRIP channels are zero-based. Never infer the lens for an event with no channel. */
internal data class SdkEventFilter(
    val kind: AlarmKind? = null,
    val channel: Int? = null,
    val newOnly: Boolean = false,
) {
    fun select(events: List<AlarmEvent>, now: Long): List<AlarmEvent> =
        AlarmHistory.filter(AlarmHistory.retain(events, now), kind, channel)
            .filter { !newOnly || !it.reviewed }
}

/** A receipt is only a suggested wall time. SDK archive searches are scoped to a single hour.
 * Keep the minute containing the event, even near midnight or a daylight-saving boundary. */
internal fun sdkArchiveMinute(event: AlarmEvent, channel: Int, now: Long, zone: ZoneId): LocalDateTime? {
    if (channel !in 0..63 || event.channel != channel) return null
    if (AlarmHistory.retain(listOf(event), now).isEmpty()) return null
    if (ObservationPolicy.archiveDay(event.receivedAtMs, zone) == null) return null
    return Instant.ofEpochMilli(event.receivedAtMs).atZone(zone).toLocalDateTime().withSecond(0).withNano(0)
}

/** Local, read-only history. The SDK owns the login, so this panel never opens another connection. */
internal class SdkEvents(
    private val host: Activity,
    private val receiver: Int,
    private val device: String,
    private val channel: Int,
    private val box: LinearLayout,
    private val openArchive: (LocalDateTime) -> Unit,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var reading: Job? = null
    private var prompt: AlertDialog? = null
    private var closed = false
    private val active get() = !closed && receiver >= 0 && !host.isFinishing && !host.isDestroyed
    private var records = emptyList<AlarmEvent>()
    private var filter = SdkEventFilter()
    private val list = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    private val load: Button = button(R.string.sdk24e_load) { read() }
    private val gap = (8 * host.resources.displayMetrics.density).toInt()

    private fun button(res: Int, click: () -> Unit) = Button(host).apply {
        isAllCaps = false
        setText(res)
        setOnClickListener { if (active) click() }
    }

    private fun note(value: String) = TextView(host).apply {
        text = value
        setPadding(gap, gap, gap, gap)
    }

    fun show() {
        if (!active) return
        box.removeAllViews()
        box.addView(note(host.getString(R.string.sdk24e_note)))
        box.addView(load)
        box.addView(note(host.getString(R.string.sdk24e_observe)))
        box.addView(button(R.string.sdk24e_exit) { host.finish() })
        box.addView(list)
    }

    private fun read() {
        if (reading?.isActive == true) return
        val id = host.intent.getStringExtra(CloudRouter.ID)
        records = emptyList()
        list.removeAllViews()
        if (id == null || !ObservationPolicy.validCamera(id)) {
            list.addView(note(host.getString(R.string.sdk24e_error)))
            return
        }
        load.isEnabled = false
        load.setText(R.string.sdk24e_loading)
        val app = host.applicationContext
        reading = scope.launch {
            val result = withContext(Dispatchers.IO) {
                CameraEventStore.load(app, id, persistRetention = false)
            }
            if (!active || id != host.intent.getStringExtra(CloudRouter.ID)) return@launch
            load.isEnabled = true
            load.setText(R.string.events_reload)
            if (result == null) {
                list.addView(note(host.getString(R.string.sdk24e_error)))
            } else {
                records = result
                filter = SdkEventFilter()
                render()
            }
        }
    }

    private fun title(value: AlarmKind?) = when (value) {
        null -> R.string.events_filter_all
        AlarmKind.HUMAN -> R.string.events_human
        AlarmKind.MOTION -> R.string.events_motion
        AlarmKind.OTHER -> R.string.events_other
    }

    private fun channelName(index: Int?) = when (index) {
        null -> host.getString(R.string.events_filter_all_channels)
        -1 -> host.getString(R.string.events_unknown_channel)
        else -> host.getString(R.string.sdk25e_channel, index + 1)
    }

    private fun choose(labels: List<String>, selected: Int, accept: (Int) -> Unit) {
        prompt?.dismiss()
        prompt = AlertDialog.Builder(host)
            .setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, index ->
                dialog.dismiss()
                if (active && index in labels.indices) {
                    accept(index)
                    render()
                }
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun render(limit: Int = PAGE) {
        list.removeAllViews()
        if (records.isEmpty()) {
            list.addView(note(host.getString(R.string.events_empty)))
            return
        }
        val kinds = listOf<AlarmKind?>(null) + AlarmKind.entries
        val channels = listOf<Int?>(null) + (records.map { it.channel ?: -1 } + channel).distinct().sorted()
        list.addView(button(title(filter.kind)) {
            choose(kinds.map { host.getString(title(it)) }, kinds.indexOf(filter.kind)) {
                filter = filter.copy(kind = kinds[it])
            }
        })
        list.addView(button(R.string.events_filter_all_channels) {
            choose(channels.map(::channelName), channels.indexOf(filter.channel)) {
                filter = filter.copy(channel = channels[it])
            }
        }.apply { text = channelName(filter.channel) })
        list.addView(CheckBox(host).apply {
            setText(R.string.sdk24e_unread)
            isChecked = filter.newOnly
            setOnClickListener {
                if (active) {
                    filter = filter.copy(newOnly = isChecked)
                    render()
                }
            }
        })
        val rows = filter.select(records, System.currentTimeMillis())
        val displayed = rows.take(limit)
        list.addView(note(host.getString(R.string.sdk24e_count, displayed.size, rows.size)).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        })
        if (filter != SdkEventFilter()) {
            list.addView(button(R.string.feed_source_reset) {
                filter = SdkEventFilter()
                render()
            })
        }
        val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
        if (displayed.any { it.channel != channel }) {
            list.addView(note(host.getString(R.string.sdk25e_scope, channel + 1)))
        }
        for (event in displayed) {
            val kind = host.getString(event.phone?.signal?.visionTitle() ?: title(event.kind))
            val state = host.getString(if (event.active) R.string.events_begin else R.string.events_end)
            val time = date.format(Date(event.receivedAtMs))
            val summary = "$kind · $state\n$time · ${channelName(event.channel ?: -1)}"
            if (event.channel != channel) {
                list.addView(note(summary))
            } else {
                list.addView(button(R.string.sdk25e_archive) {
                    proposed(event)?.let { confirm(event, it) }
                }.apply {
                    text = "$summary\n${host.getString(R.string.sdk25e_archive)}"
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                })
            }
        }
        if (limit < rows.size) list.addView(button(R.string.sdk24e_more) { render(limit + PAGE) })
    }

    private fun proposed(event: AlarmEvent): LocalDateTime? {
        if (!active || !box.isShown || event !in records) return null
        val zone = ZoneId.systemDefault()
        val minute = sdkArchiveMinute(event, channel, System.currentTimeMillis(), zone) ?: run { render(); return null }
        return minute.withSecond(Instant.ofEpochMilli(event.receivedAtMs).atZone(zone).second)
    }

    private fun confirm(event: AlarmEvent, minute: LocalDateTime) {
        if (proposed(event) == null) return
        val received = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
            .format(Date(event.receivedAtMs))
        val whenOnCamera = minute.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT, FormatStyle.MEDIUM))
        prompt = AlertDialog.Builder(host)
            .setTitle(R.string.events_archive)
            .setMessage(host.getString(R.string.sdk25e_confirm, received, channel + 1, whenOnCamera))
            .setPositiveButton(R.string.sdk25e_search) { _, _ ->
                if (proposed(event) != null) openArchive(minute)
            }
            .setNeutralButton(R.string.sdk25e_adjust) { _, _ ->
                if (proposed(event) != null) adjust(event, minute)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun adjust(event: AlarmEvent, minute: LocalDateTime) {
        prompt = DatePickerDialog(host, { _, year, month, day ->
            if (proposed(event) != null && year in 1970..9999) {
                prompt = TimePickerDialog(host, { _, hour, min ->
                    confirm(event, LocalDateTime.of(year, month + 1, day, hour, min))
                }, minute.hour, minute.minute, true).apply {
                    setTitle(R.string.sdk24m_clock)
                    show()
                }
            }
        }, minute.year, minute.monthValue - 1, minute.dayOfMonth).apply { show() }
    }

    // No push manager or global alarm listener. Do not retain, parse, or display unscoped payloads.
    @Suppress("UNUSED_PARAMETER")
    fun onResult(msg: Message, details: MsgContent?) = Unit

    override fun close() {
        if (closed) return
        closed = true
        scope.cancel()
        prompt?.dismiss()
        prompt = null
        records = emptyList()
        list.removeAllViews()
        box.removeAllViews()
    }

    private companion object {
        const val PAGE = 15
    }
}
