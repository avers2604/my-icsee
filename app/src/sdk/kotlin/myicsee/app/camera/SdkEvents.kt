package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.os.Message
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

/** Local, read-only history. The SDK owns the login, so this panel never opens another connection. */
internal class SdkEvents(
    private val host: Activity,
    private val receiver: Int,
    private val device: String,
    private val channel: Int,
    private val box: LinearLayout,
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
        else -> host.getString(R.string.channel_number, index)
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
        val lines = displayed.joinToString("\n\n") { event ->
            val kind = host.getString(title(event.kind))
            val state = host.getString(if (event.active) R.string.events_begin else R.string.events_end)
            val time = date.format(Date(event.receivedAtMs))
            "$kind · $state\n$time · ${channelName(event.channel ?: -1)}"
        }
        if (lines.isNotEmpty()) list.addView(note(lines))
        if (limit < rows.size) list.addView(button(R.string.sdk24e_more) { render(limit + PAGE) })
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
