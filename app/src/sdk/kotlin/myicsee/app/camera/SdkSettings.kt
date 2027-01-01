package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.lib.EUIMSG
import com.lib.MsgContent
import com.manager.device.DeviceManager
import com.manager.device.config.DevConfigInfo
import com.manager.device.config.DevConfigManager
import myicsee.app.R
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/** One request per session. A write is followed by a fresh query even when the acknowledgement is lost. */
internal class SdkSettings(
    private val host: Activity,
    private val receiver: Int,
    private val device: String,
    private val channel: Int,
    private val box: LinearLayout,
    private val connected: () -> Boolean = { true },
) : AutoCloseable {
    var onRead: ((SdkSection) -> Unit)? = null
    private val ui = Handler(Looper.getMainLooper())
    private var next: Pending? = null
    private var closed = false
    private var prompt: AlertDialog? = null
    private var abilities: DvripAlarmAbilities? = null
    internal val busy get() = next != null || prompt?.isShowing == true
    private val active get() = !closed && !host.isFinishing && !host.isDestroyed && receiver >= 0
    private val timeout = Runnable { next?.let { complete(it.id, null) } }

    private class Pending(val id: Int, val write: Boolean, val accept: (String?) -> Unit)

    fun show() {
        if (!active || next != null) return
        box.removeAllViews()
        note(host.getString(R.string.sdk24_cfg_note, channel + 1))
        settingsGroups.forEach { (title, items) ->
            PlayerControls.heading(box, title)
            items.forEach { section ->
                button(host.getString(section.title)) { read(section) }
            }
        }
    }

    private fun note(value: String) {
        box.addView(TextView(host).apply {
            text = value
            val space = (8 * resources.displayMetrics.density).toInt()
            setPadding(space, space, space, space)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        })
    }

    private fun button(label: String, click: () -> Unit) {
        box.addView(Button(host).apply {
            PlayerControls.tile(this, 0, 0)
            text = label
            setOnClickListener { if (active && next == null && prompt?.isShowing != true) click() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = LiveLayout.dp(host, 5)
        })
    }

    fun openLight() {
        if (active && connected() && !busy) read(SdkSection.LIGHT)
    }

    private fun read(section: SdkSection) {
        if (section == SdkSection.CAPABILITIES) abilities = null
        request(section) { json ->
            val snapshot = json?.let { SdkSnapshot.read(section, channel, it) }
            if (section == SdkSection.CAPABILITIES && snapshot != null) {
                abilities = DvripAlarmAbilities(snapshot.data)
            }
            render(section, snapshot)
        }
    }

    private fun render(section: SdkSection, state: SdkSnapshot?, result: Int? = null) {
        box.removeAllViews()
        button(host.getString(R.string.diag_back)) { show() }
        note(host.getString(section.title))
        if (result != null) note(host.getString(result))
        val fields = state?.fields(abilities).orEmpty()
        val info = state?.observations().orEmpty()
        if (active && connected() && (info.isNotEmpty() || fields.isNotEmpty())) onRead?.invoke(section)
        if (result == null && info.isEmpty() && fields.isEmpty()) note(host.getString(R.string.sdk24_cfg_unavailable))
        info.forEach { (title, value) ->
            val display = if (section == SdkSection.STREAMS) when (value) {
                "✓" -> host.getString(R.string.smart_on)
                "−" -> host.getString(R.string.smart_off)
                else -> value
            } else if (section != SdkSection.ROUTE) value else when (value) {
                "✓" -> host.getString(R.string.sdk24_link_up)
                "−" -> host.getString(R.string.sdk24_link_down)
                else -> value
            }
            note(host.getString(R.string.smart_property, host.getString(title), display))
        }
        val schedule = fields.filter { it.timed() }
        if (schedule.isNotEmpty()) button(host.getString(R.string.sdk24_adjust_time)) {
            val options = schedule.map { it.label() + "  " + it.formatted(it.value) }.toTypedArray()
            prompt = AlertDialog.Builder(host).setTitle(R.string.sdk24_adjust_time)
                .setItems(options) { _, i -> edit(section, schedule[i]) }
                .setNegativeButton(android.R.string.cancel, null).show()
        }
        fields.filterNot { it.timed() }.forEach { field ->
            val label = host.getString(R.string.smart_property, field.label(), field.formatted(field.value))
            if (field.writable) button(label) { edit(section, field) } else note(label)
        }
        if (fields.any { !it.writable }) note(host.getString(R.string.sdk24_readonly))
        button(host.getString(R.string.sdk24_reload)) { read(section) }
    }

    private fun SdkField.timed() = title == R.string.sdk24_start_time || title == R.string.sdk24_end_time

    private fun SdkField.label() = when {
        timed() -> host.getString(R.string.sdk24_window, (slot - 1) / 16 + 1, (slot - 1) % 16 + 1, host.getString(title))
        slot > 0 -> host.getString(title) + " №$slot"
        else -> host.getString(title)
    }

    private fun SdkField.formatted(number: Int): String = when {
        timed() -> String.format(Locale.ROOT, "%02d:%02d:%02d", number / 3600, number / 60 % 60, number % 60)
        title == R.string.smart_field_day_night -> host.getString(nightNames[number])
        bounds == 0..1 -> host.getString(if (number == 1) R.string.smart_on else R.string.smart_off)
        title == R.string.diag_mode -> host.getString(modeNames[number])
        else -> number.toString()
    }

    private fun edit(section: SdkSection, field: SdkField) {
        if (!field.timed() && field.bounds == 0..1) {
            confirm(section, field, 1 - field.value)
            return
        }
        val builder = AlertDialog.Builder(host).setTitle(field.label())
            .setNegativeButton(android.R.string.cancel, null)
        if (field.title == R.string.diag_mode || field.title == R.string.smart_field_day_night) {
            val names = if (field.title == R.string.diag_mode) modeNames else nightNames
            prompt = builder.setSingleChoiceItems(names.map { host.getString(it) }.toTypedArray(), field.value) { d, mode ->
                d.dismiss()
                if (field.value != mode) confirm(section, field, mode)
            }.show()
            return
        }
        val input = EditText(host).apply {
            inputType = if (field.timed()) InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
                else InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(if (field.timed()) 8 else 5))
            setText(if (field.timed()) field.formatted(field.value) else field.value.toString())
            selectAll()
            contentDescription = field.label()
        }
        val hint = if (field.timed()) field.formatted(field.bounds.first) + " – " + field.formatted(field.bounds.last)
            else host.getString(R.string.smart_range, field.bounds.first, field.bounds.last)
        val dialog = builder.setMessage(hint)
            .setView(input).setPositiveButton(android.R.string.ok, null).show()
        prompt = dialog
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val raw = input.text.toString()
            val value = if (field.timed()) myicsee.core.RecordingPolicy.section("0 00:00:00-$raw")?.end
                else raw.toIntOrNull()
            if (value == null || value !in field.bounds || value == field.value) {
                input.error = host.getString(R.string.smart_invalid_value)
            } else {
                dialog.dismiss()
                confirm(section, field, value)
            }
        }
    }

    private fun confirm(section: SdkSection, field: SdkField, target: Int) {
        if (!active) return
        val warning = if (section == SdkSection.BLIND || section == SdkSection.LOSS) {
            "\n" + host.getString(R.string.camera26_sensor_notice)
        } else if (section == SdkSection.OVERLAYS) {
            "\n" + host.getString(R.string.camera26_overlay_notice)
        } else if (section == SdkSection.ORIENTATION) {
            "\n" + host.getString(R.string.sdk25_orientation_warning)
        } else if (field.timed()) {
            "\n" + host.getString(R.string.sdk24_schedule_warning)
        } else if (field.title == R.string.diag_mode && target == 2) {
            "\n" + host.getString(R.string.diag_record_off_warning)
        } else ""
        prompt = AlertDialog.Builder(host).setTitle(host.getString(R.string.sdk24_confirm_channel, channel + 1))
            .setMessage(host.getString(R.string.smart_change_confirm, field.label(), field.formatted(field.value),
                field.formatted(target)) + warning)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val required = when {
                    field.title == R.string.smart_field_tracking && target == 1 ->
                        SdkSection.PERSON to R.string.smart_field_human
                    field.title == R.string.smart_field_human && target == 0 ->
                        SdkSection.TRACK to R.string.smart_field_tracking
                    else -> null
                }
                if (required == null) {
                    applyIfCurrent(section, field, target)
                } else {
                    request(required.first) { raw ->
                        val state = raw?.let { SdkSnapshot.read(required.first, channel, it) }
                        val current = state?.fields(abilities)?.singleOrNull { it.title == required.second }
                        if (current?.value == target && current.writable && box.isShown) {
                            applyIfCurrent(section, field, target)
                        } else {
                            render(section, null, if (target == 1) R.string.sdk24_check_human else R.string.sdk24_check_track)
                        }
                    }
                }
            }.show()
    }

    private fun applyIfCurrent(section: SdkSection, field: SdkField, target: Int) {
        request(section) { raw ->
            val before = raw?.let { SdkSnapshot.read(section, channel, it) }
            val update = before?.change(field, target, abilities)
            if (before == null || update == null || !box.isShown || !connected()) {
                render(section, before, R.string.smart_not_sent)
            } else {
                request(section, update) {
                    request(section) { actual ->
                        val after = actual?.let { SdkSnapshot.read(section, channel, it) }
                        val ok = actual != null && before.verifies(actual, field, target, abilities)
                        render(section, after, if (ok) R.string.sdk24_verified else R.string.smart_uncertain)
                    }
                }
            }
        }
    }

    private fun request(section: SdkSection, write: String? = null, accept: (String?) -> Unit) {
        if (!active || next != null) return
        if (!connected()) {
            render(section, null, R.string.sdk24_cfg_unavailable)
            return
        }
        val id = serial.incrementAndGet()
        val ch = if (section.global) -1 else channel
        check(write == null || !section.global)
        next = Pending(id, write != null, accept)
        box.removeAllViews()
        note(host.getString(if (write == null) R.string.sdk24_reading else R.string.sdk24_writing))
        ui.postDelayed(timeout, 8_000L)
        runCatching {
            val api = DeviceManager.getInstance().getDevConfigManager(device)
            val operation = DevConfigInfo.create(Listener(this, id))
            operation.setJsonName(section.key)
            operation.setChnId(ch)
            operation.setSeq(id)
            operation.setTryAgainNum(0)
            if (write == null) {
                api.getDevConfig(operation)
            } else {
                operation.setJsonData(write)
                api.setDevConfig(operation)
            }
        }.onFailure { complete(id, null) }
    }

    /** The manager owns its own receiver. Only consume activity callbacks if the SDK echoed our token. */
    fun onResult(msg: Message, details: MsgContent?) {
        val wait = next ?: return
        if (details?.seq != wait.id) return
        if (msg.what != if (wait.write) EUIMSG.DEV_SET_CONFIG else EUIMSG.DEV_GET_CONFIG) return
        complete(wait.id, if (msg.arg1 >= 0) payload(details.pData) else null)
    }

    private fun complete(id: Int, json: String?) {
        if (!active) return
        val wait = next?.takeIf { it.id == id } ?: return
        next = null
        ui.removeCallbacks(timeout)
        wait.accept(json)
    }

    /** Copy payloads before leaving vendor callbacks. No raw device JSON in storage, log or UI. */
    private class Listener(owner: SdkSettings, val id: Int) : DevConfigManager.OnDevConfigResultListener {
        private val reference = WeakReference(owner)

        private fun deliver(raw: String?) {
            reference.get()?.ui?.post { reference.get()?.complete(id, raw) }
        }

        override fun onSuccess(devId: String?, msgId: Int, result: Any?) {
            if (devId != null && devId != reference.get()?.device) return
            val text = when (result) {
                is ByteArray -> payload(result)
                is String -> result
                is JSONObject -> result.toString()
                is Map<*, *> -> runCatching { JSONObject(result).toString() }.getOrNull()
                is DevConfigInfo<*> -> result.jsonData
                else -> null
            }
            // Some SDK versions deliver raw read data only to onFunSDKResult.
            if (msgId == EUIMSG.DEV_SET_CONFIG) deliver(null)
            else if (text != null && text.length in 2..SdkSnapshot.MAX_BYTES && text.trimStart().startsWith("{")) deliver(text)
        }

        override fun onFailed(devId: String?, msgId: Int, key: String?, error: Int) = deliver(null)

        override fun onFunSDKResult(msg: Message?, details: MsgContent?) {
            when (msg?.what) {
                EUIMSG.DEV_SET_CONFIG -> deliver(null)
                EUIMSG.DEV_GET_CONFIG -> payload(details?.pData)?.let(::deliver)
            }
        }
    }

    override fun close() {
        closed = true
        next = null
        ui.removeCallbacksAndMessages(null)
        prompt?.dismiss()
        prompt = null
        box.removeAllViews()
    }

    private companion object {
        val serial = AtomicInteger(24000)
        val nightNames = listOf(R.string.night_auto, R.string.night_day, R.string.night_night, R.string.night_schedule)
        val modeNames = listOf(R.string.diag_schedule, R.string.diag_always, R.string.diag_off)

        fun payload(bytes: ByteArray?): String? =
            bytes?.takeIf { it.size in 2..SdkSnapshot.MAX_BYTES }?.toString(Charsets.UTF_8)?.trimEnd('\u0000', '\n', '\r')
    }
}

internal val settingsGroups = listOf(
    R.string.camera26_image to listOf(SdkSection.LIGHT, SdkSection.NIGHT, SdkSection.IMAGE, SdkSection.ORIENTATION, SdkSection.OVERLAYS),
    R.string.camera26_activity to listOf(SdkSection.PERSON, SdkSection.TRACK, SdkSection.MOTION, SdkSection.BLIND, SdkSection.LOSS),
    R.string.camera26_media to listOf(SdkSection.RECORD, SdkSection.STORAGE, SdkSection.STREAMS, SdkSection.SPEAKER, SdkSection.MIC, SdkSection.MIC_ALT),
    R.string.camera26_device to listOf(SdkSection.SYSTEM, SdkSection.CAPABILITIES, SdkSection.CHANNEL, SdkSection.ROUTE, SdkSection.NETWORK),
)
