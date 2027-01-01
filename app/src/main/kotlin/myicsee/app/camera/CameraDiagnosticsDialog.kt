package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.text.InputFilter
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import myicsee.app.R
import myicsee.core.ChannelPolicy
import myicsee.core.RecordingPolicy
import java.util.Locale

private const val DAILY_WINDOWS = 6
private const val MODE_COUNT = 3
private const val SECONDS_PER_HOUR = 3600
private const val SECONDS_PER_MINUTE = 60
private const val VALUE_DIGITS = 3
private const val VOLUME_MAX = 100
private const val WEEK_DAYS = 7

/** One explicit query per group. Typed, freshly verified writes only. */
internal class CameraDiagnosticsDialog(
    private val activity: Activity,
    private val camera: CameraProfile,
    private val playback: LivePlaybackReport?,
    private val failure: Int? = null,
) : AutoCloseable {
    constructor(activity: Activity, camera: CameraProfile) : this(activity, camera, null)

    private var dialog: AlertDialog? = null

    @Volatile private var closed = false

    @Volatile private var client: DvripLightingClient? = null

    private fun builder() = AlertDialog.Builder(activity).setTitle(R.string.diag_title)

    private fun replace(next: AlertDialog) {
        if (closed || activity.isFinishing) return
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = next
        next.setOnDismissListener { close() }
        next.show()
    }

    fun show() {
        val groups = DvripLightingClient.DiagnosticGroup.values()
        val form = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        connection(form)
        failure?.let { code ->
            form.addView(
                TextView(activity).apply {
                    text =
                        activity.getString(R.string.repair_last, activity.getString(code))
                },
            )
        }
        playback?.let { report ->
            form.addView(TextView(activity).apply { text = report.describe(activity) })
        }
        form.addView(TextView(activity).apply {
            text = CameraVault.controlAccess(activity, camera).description(activity, camera, classicOnly = true)
        })
        form.addView(TextView(activity).apply { setText(R.string.diag_notice) })
        form.addView(TextView(activity).apply { setText(R.string.access23_help) })
        for (group in groups) {
            form.addView(
                Button(activity).apply {
                    setAllCaps(false)
                    setText(groupLabel(group))
                    setOnClickListener { query(group) }
                },
            )
        }
        replace(
            builder()
                .setView(ScrollView(activity).apply { addView(form) })
                .setNegativeButton(android.R.string.cancel, null)
                .create(),
        )
    }

    private fun connection(form: LinearLayout) {
        val result = TextView(activity).apply {
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        if (SdkEntry.enabled && !CloudProvider.AVAILABLE) {
            val label = TextView(activity).apply { text = SdkEntry.summary(activity, camera) }
            form.addView(label)
            form.addView(Button(activity).apply {
                isAllCaps = false
                setText(R.string.camera26_connection)
                setOnClickListener {
                    val host = activity as? CameraPreviewActivity
                    if (host != null && !host.cameraCommand(CameraCommand.CONNECTION)) {
                        label.setText(R.string.camera26_vpn)
                    }
                }
            })
            val prefs = activity.getSharedPreferences("viewer17", 0)
            val key = camera.id + ".localAccess26"
            if (prefs.contains(key)) form.addView(Button(activity).apply {
                isAllCaps = false
                setText(R.string.camera26_forget)
                setOnClickListener {
                    prefs.edit().remove(key).apply()
                    label.text = SdkEntry.summary(activity, camera)
                    visible(false)
                }
            })
        }
        if (SdkEntry.enabled && !CloudProvider.AVAILABLE) {
            form.addView(TextView(activity).apply { setText(R.string.cloud_disabled) })
        }
        form.addView(result)
        form.addView(Button(activity).apply {
            isAllCaps = false
            setText(R.string.camera26_probe)
            setOnClickListener {
                if (closed || !isEnabled) return@setOnClickListener
                isEnabled = false
                result.setText(R.string.camera26_wait)
                Thread({
                    val start = android.os.SystemClock.elapsedRealtime()
                    val network = CameraReachability.network(activity, camera)
                    val reached = network != null && CameraReachability.test(activity, camera)
                    val elapsed = android.os.SystemClock.elapsedRealtime() - start
                    activity.runOnUiThread {
                        if (!closed && !activity.isFinishing && isAttachedToWindow) {
                            isEnabled = true
                            result.text = when {
                                network == null || CameraReachability.network(activity, camera) != network ->
                                    activity.getString(R.string.camera26_offline)
                                reached -> activity.getString(R.string.camera26_pass, elapsed)
                                else -> activity.getString(R.string.camera26_failed)
                            }
                        }
                    }
                }, "MyICSee-video-check").start()
            }
        })
    }

    private fun query(group: DvripLightingClient.DiagnosticGroup) {
        if (closed) return
        replace(
            builder()
                .setMessage(
                    R.string.camera_dvrip_loading,
                ).setNegativeButton(android.R.string.cancel, null)
                .create(),
        )
        val current = DvripLightingClient(activity, camera, false)
        client = current
        Thread({
            try {
                cameraRequest {
                    if (closed) return@Thread
                    val login = CameraVault.controlLogin(activity, camera)
                    val value = current.inspectDiagnostic(login.user, login.password, group)
                    activity.runOnUiThread { if (!closed && !activity.isFinishing) Report(group, value).display() }
                }
            } catch (e: java.io.IOException) {
                failure(e)
            } finally {
                current.close()
                if (client === current) client = null
            }
        }, "MyICSee-diagnostics").start()
    }

    private fun failure(e: java.io.IOException) {
        val id = cameraError(e, R.string.camera_dvrip_failed)
        activity.runOnUiThread {
            if (!closed && !activity.isFinishing) {
                message(id)
                DvripFeedback.failure(dialog, camera.host())
            }
        }
    }

    private fun message(id: Int) {
        replace(
            builder()
                .setMessage(id)
                .setPositiveButton(R.string.diag_back) { _, _ -> show() }
                .setNegativeButton(android.R.string.cancel, null)
                .create(),
        )
        // Override auto-dismiss to keep the replacement dialog alive.
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener { show() }
    }

    private inner class Report(
        val group: DvripLightingClient.DiagnosticGroup,
        val root: Any?,
    ) {
        val form = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        fun line(
            label: Int,
            value: Any?,
        ) {
            form.addView(
                TextView(activity).apply {
                    text =
                        activity.getString(
                            R.string.diag_property,
                            activity.getString(label),
                            value?.toString() ?: activity.getString(R.string.camera_dvrip_unknown),
                        )
                },
            )
        }

        fun editable(
            field: DvripSmartField,
            label: Int,
        ) {
            val value = field.read(root)
            line(label, value)
            if (value != null) {
                form.addView(
                    Button(activity).apply {
                        setAllCaps(false)
                        text = activity.getString(R.string.diag_edit, activity.getString(label))
                        setOnClickListener { edit(field, label, value) }
                    },
                )
            }
        }

        val channel = DiagnosticValues.channel(root)

        fun display() {
            when (group) {
                DvripLightingClient.DiagnosticGroup.SYSTEM -> {
                    line(R.string.diag_model, DiagnosticValues.safeText(channel, "DeviceModel"))
                    line(R.string.diag_firmware, DiagnosticValues.safeText(channel, "SoftWareVersion"))
                    line(R.string.diag_hardware, DiagnosticValues.safeText(channel, "HardWareVersion"))
                    line(
                        R.string.diag_channels,
                        ChannelPolicy.count(channel?.opt("VideoInChannel"), channel?.opt("DigChannel")),
                    )
                }
                DvripLightingClient.DiagnosticGroup.STORAGE -> {
                    val capacity = DiagnosticValues.storage(root)
                    line(R.string.diag_total, capacity?.totalMb)
                    line(R.string.diag_free, capacity?.freeMb)
                    line(R.string.diag_used, capacity?.let { it.totalMb - it.freeMb })
                    form.addView(TextView(activity).apply { setText(R.string.diag_storage_note) })
                }
                DvripLightingClient.DiagnosticGroup.RECORD -> recording()
                DvripLightingClient.DiagnosticGroup.IMAGE -> {
                    for ((field, label) in listOf(
                        DvripSmartField.BRIGHTNESS to R.string.diag_brightness,
                        DvripSmartField.CONTRAST to R.string.diag_contrast,
                        DvripSmartField.SATURATION to R.string.diag_saturation,
                        DvripSmartField.HUE to R.string.diag_hue,
                        DvripSmartField.SHARPNESS to R.string.diag_sharpness,
                    )) {
                        editable(field, label)
                    }
                    form.addView(TextView(activity).apply { setText(R.string.diag_image_note) })
                }
                DvripLightingClient.DiagnosticGroup.MOTION_TIMING -> {
                    editable(DvripSmartField.MOTION_RECORD_SECONDS, R.string.diag_alarm_record_seconds)
                    editable(DvripSmartField.ALARM_LIGHT_SECONDS, R.string.diag_alarm_light_seconds)
                }
                DvripLightingClient.DiagnosticGroup.WHITE_LIGHT -> {
                    editable(DvripSmartField.WHITE_BRIGHTNESS, R.string.diag_white_brightness)
                    editable(DvripSmartField.WHITE_SECONDS, R.string.diag_white_seconds)
                }
                else -> audio()
            }
            replace(
                builder()
                    .setTitle(groupLabel(group))
                    .setView(ScrollView(activity).apply { addView(form) })
                    .setPositiveButton(R.string.diag_back, null)
                    .setNegativeButton(android.R.string.cancel, null)
                    .create(),
            )
            dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener { show() }
        }

        private fun recording() {
            val mode = DvripSmartField.RECORD_MODE.read(root)
            line(R.string.diag_mode, mode?.let { modeName(activity, it) })
            if (mode != null) {
                form.addView(
                    Button(activity).apply {
                        setAllCaps(false)
                        setText(R.string.diag_change_mode)
                        setOnClickListener { chooseMode(mode) }
                    },
                )
            }
            form.addView(TextView(activity).apply { text = schedule(activity, channel) })
            editable(DvripSmartField.PRE_RECORD, R.string.diag_prerecord)
            editable(DvripSmartField.FILE_LENGTH, R.string.diag_filelength)
        }

        private fun audio() {
            line(R.string.diag_left, DiagnosticValues.number(channel, "LeftVolume", 0, VOLUME_MAX))
            line(R.string.diag_right, DiagnosticValues.number(channel, "RightVolume", 0, VOLUME_MAX))
            if (group ==
                DvripLightingClient.DiagnosticGroup.SPEAKER
            ) {
                editable(DvripSmartField.SPEAKER_VOLUME, R.string.diag_paired_volume)
            }
            if (group ==
                DvripLightingClient.DiagnosticGroup.MIC
            ) {
                editable(DvripSmartField.MIC_VOLUME, R.string.diag_paired_volume)
            }
            form.addView(
                TextView(activity).apply {
                    setText(
                        if (group ==
                            DvripLightingClient.DiagnosticGroup.MIC_ALT
                        ) {
                            R.string.diag_mic_alt_note
                        } else {
                            R.string.diag_paired_note
                        },
                    )
                },
            )
        }
    }

    private fun chooseMode(expected: Int) {
        val labels = Array(MODE_COUNT) { modeName(activity, it) }
        replace(
            builder()
                .setTitle(R.string.diag_change_mode)
                .setSingleChoiceItems(labels, expected) { _, target ->
                    if (!closed &&
                        target != expected
                    ) {
                        confirm(DvripSmartField.RECORD_MODE, R.string.diag_mode, expected, target)
                    }
                }.setNegativeButton(android.R.string.cancel, null)
                .create(),
        )
    }

    private fun edit(
        field: DvripSmartField,
        label: Int,
        expected: Int,
    ) {
        val input =
            EditText(activity).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setSingleLine(true)
                isSaveEnabled = false
                filters = arrayOf(InputFilter.LengthFilter(VALUE_DIGITS))
                setText(activity.getString(R.string.device_number, expected))
            }
        replace(
            builder()
                .setMessage(activity.getString(R.string.smart_range, field.min, field.max))
                .setView(input)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create(),
        )
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            val target = input.text.toString().toIntOrNull()
            if (target == null ||
                !field.valid(target) ||
                target == expected
            ) {
                input.error = activity.getString(R.string.smart_invalid_value)
                return@setOnClickListener
            }
            confirm(field, label, expected, target)
        }
    }

    private fun confirm(
        field: DvripSmartField,
        label: Int,
        expected: Int,
        target: Int,
    ) {
        replace(
            builder()
                .setMessage(
                    activity.getString(
                        R.string.smart_change_confirm,
                        activity.getString(label),
                        if (field == DvripSmartField.RECORD_MODE) modeName(activity, expected) else expected.toString(),
                        if (field == DvripSmartField.RECORD_MODE) modeName(activity, target) else target.toString(),
                    ) + "\n" +
                        activity.getString(R.string.diag_write_note) +
                        (
                            if (field == DvripSmartField.RECORD_MODE &&
                                target == 2
                            ) {
                                "\n" + activity.getString(R.string.diag_record_off_warning)
                            } else {
                                ""
                            }
                        ),
                ).setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create(),
        )
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            if (closed) return@setOnClickListener
            replace(
                builder()
                    .setMessage(
                        R.string.camera_dvrip_loading,
                    ).setNegativeButton(android.R.string.cancel, null)
                    .create(),
            )
            val current = DvripLightingClient(activity, camera, false)
            client = current
            Thread({
                try {
                    cameraRequest {
                        if (closed) return@Thread
                        val login = CameraVault.controlLogin(activity, camera)
                        val change = current.setSmart(login.user, login.password, field, expected, target)
                        val id =
                            when (change) {
                                DvripLightingClient.Change.VERIFIED -> R.string.smart_verified
                                DvripLightingClient.Change.NOT_SENT -> R.string.smart_not_sent
                                else -> R.string.smart_uncertain
                            }
                        activity.runOnUiThread { if (!closed && !activity.isFinishing) message(id) }
                    }
                } catch (e: java.io.IOException) {
                    failure(e)
                } finally {
                    current.close()
                    if (client === current) client = null
                }
            }, "MyICSee-device-settings").start()
        }
    }

    override fun close() {
        closed = true
        client?.close()
        client = null
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = null
    }
}

private fun groupLabel(group: DvripLightingClient.DiagnosticGroup) =
    when (group) {
        DvripLightingClient.DiagnosticGroup.SYSTEM -> R.string.diag_system
        DvripLightingClient.DiagnosticGroup.STORAGE -> R.string.diag_storage
        DvripLightingClient.DiagnosticGroup.RECORD -> R.string.diag_record
        DvripLightingClient.DiagnosticGroup.IMAGE -> R.string.diag_image
        DvripLightingClient.DiagnosticGroup.SPEAKER -> R.string.diag_speaker
        DvripLightingClient.DiagnosticGroup.MIC -> R.string.diag_mic
        DvripLightingClient.DiagnosticGroup.MIC_ALT -> R.string.diag_mic_alt
        DvripLightingClient.DiagnosticGroup.MOTION_TIMING -> R.string.diag_motion_timing
        DvripLightingClient.DiagnosticGroup.WHITE_LIGHT -> R.string.diag_white_light
    }

private fun modeName(
    activity: Activity,
    mode: Int,
) = activity.getString(
    when (mode) {
        0 -> R.string.diag_schedule
        1 -> R.string.diag_always
        2 -> R.string.diag_off
        else -> R.string.camera_dvrip_unknown
    },
)

private fun schedule(
    activity: Activity,
    channel: org.json.JSONObject?,
): String = scheduleLines(activity, channel) ?: activity.getString(R.string.diag_schedule_unknown)

private fun scheduleLines(
    activity: Activity,
    channel: org.json.JSONObject?,
): String? {
    val rows = channel?.optJSONArray("TimeSection") ?: return null
    val masks = channel.optJSONArray("Mask") ?: return null
    if (rows.length() != WEEK_DAYS ||
        masks.length() != WEEK_DAYS
    ) {
        return null
    }
    val lines = mutableListOf(activity.getString(R.string.diag_schedule_note))
    val valid =
        (0 until WEEK_DAYS).all { i ->
            val enabled = windows(rows.optJSONArray(i), masks.optJSONArray(i))
            if (enabled != null) {
                lines.add(
                    activity.getString(R.string.diag_day_slot, i + 1) + ": " +
                        enabled.ifEmpty { listOf(activity.getString(R.string.diag_no_sections)) }.joinToString(", "),
                )
            }
            enabled != null
        }
    return if (valid) lines.joinToString("\n") else null
}

private fun windows(
    row: org.json.JSONArray?,
    mask: org.json.JSONArray?,
): List<String>? {
    if (row == null || mask == null) return null
    if (row.length() !in 1..DAILY_WINDOWS || row.length() != mask.length()) return null
    val enabled = mutableListOf<String>()
    val valid =
        (0 until row.length()).all { j ->
            val section = RecordingPolicy.section(row.opt(j))
            val code = mask.opt(j) as? String
            if (section == null || code == null || !code.matches(Regex("0[xX][0-9a-fA-F]{1,8}"))) {
                false
            } else {
                if (section.enabled) enabled.add(time(section.start) + "–" + time(section.end) + " · " + code)
                true
            }
        }
    return if (valid) enabled else null
}

private fun time(n: Int) =
    String.format(
        Locale.ROOT,
        "%02d:%02d:%02d",
        n / SECONDS_PER_HOUR,
        n / SECONDS_PER_MINUTE % SECONDS_PER_MINUTE,
        n % SECONDS_PER_MINUTE,
    )
