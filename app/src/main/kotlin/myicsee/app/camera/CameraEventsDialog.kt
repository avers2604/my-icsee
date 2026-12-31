package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import myicsee.app.R
import myicsee.core.AlarmEvent
import myicsee.core.AlarmHistory
import myicsee.core.AlarmJournal
import myicsee.core.AlarmKind
import myicsee.core.AlarmPolicy
import myicsee.core.CameraAlertFilter
import myicsee.core.ObservationAdmission
import myicsee.core.ObservationPolicy
import java.text.DateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

private const val HISTORY_HEIGHT_DP = 240
private const val LAST_CHANNEL = 63
private const val MAX_ROWS = 100
private const val REFRESH_DELAY_MS = 200L
private const val MINUTE_SECONDS = 60
private const val TICK_MS = 1000L

/** Explicit foreground observation; no persistent media or background security guarantee. */
@Suppress("TooManyFunctions") // Session and display lifecycle share one dialog owner.
internal class CameraEventsDialog(
    private val activity: Activity,
    private val camera: CameraProfile,
    private val archiveSelection: ArchiveSelection,
) : AutoCloseable {
    fun interface ArchiveSelection {
        fun selected(
            day: LocalDate,
            channel: Int?,
            second: Int,
        )
    }

    private var archiveChoice: AlertDialog? = null
    private var backgroundButton: Button? = null
    private var displayedOwner: ObservationAdmission.Lease? = null
    private var muteButton: Button? = null
    private val gate = ObservationAdmission.shared
    private var archiveButton: Button? = null
    private val journal = AlarmJournal()
    private val notifications = CameraEventNotifications(activity)

    @Volatile private var saved: List<AlarmEvent> = emptyList()

    @Volatile private var persist = true
    private var filterKind: AlarmKind? = null
    private var phoneOnly = false
    private var filterChannel: Int? = null
    private var duration = ObservationPolicy.durations.first()
    private var systemAlerts = false
    private var storage: TextView? = null
    private var clearButton: Button? = null
    private var clearConsent: AlertDialog? = null
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var closed = false

    @Volatile private var stopping = false

    @Volatile private var client: DvripLightingClient? = null
    private var dialog: AlertDialog? = null
    private var status: TextView? = null
    private var history: TextView? = null
    private var button: Button? = null

    @Volatile private var policy = AlarmPolicy.OFF
    private val alertFilter = CameraAlertFilter()
    private var refreshPending = false
    private val refresh =
        Runnable {
            refreshPending = false
            render()
        }
    private val backgroundRefresh =
        object : Runnable {
            override fun run() {
                if (!closed) {
                    refreshBackground()
                    main.postDelayed(this, TICK_MS)
                }
            }
        }

    private inner class Controls(
        val form: LinearLayout,
    ) {
        fun preferences() {
            val choices = Spinner(activity)
            val labels =
                listOf(
                    R.string.events_off,
                    R.string.events_human_only,
                    R.string.events_all,
                ).map { activity.getString(it) }
            choices.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, labels)
            choices.onItemSelectedListener =
                object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(
                        parent: AdapterView<*>?,
                        view: android.view.View?,
                        position: Int,
                        id: Long,
                    ) {
                        policy = AlarmPolicy.entries.getOrElse(position) { AlarmPolicy.OFF }
                    }

                    override fun onNothingSelected(parent: AdapterView<*>?) {
                        policy = AlarmPolicy.OFF
                    }
                }
            form.addView(choices)
            val durations = Spinner(activity)
            durations.adapter =
                ArrayAdapter(
                    activity,
                    android.R.layout.simple_spinner_dropdown_item,
                    ObservationPolicy.durations.map {
                        if (it >= MINUTE_SECONDS) {
                            activity.getString(R.string.events20_minutes, it / MINUTE_SECONDS)
                        } else {
                            activity.getString(R.string.events_duration, it)
                        }
                    },
                )
            durations.onItemSelectedListener =
                object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(
                        parent: AdapterView<*>?,
                        view: android.view.View?,
                        position: Int,
                        id: Long,
                    ) {
                        duration =
                            ObservationPolicy.durations.getOrElse(position) { ObservationPolicy.durations.first() }
                    }

                    override fun onNothingSelected(parent: AdapterView<*>?) {
                        duration = ObservationPolicy.durations.first()
                    }
                }
            form.addView(durations)
        }

        private fun changeBackground() {
            if (closed || client != null) return
            val owner = gate.owner(camera.id, camera.host())
            val alertMode = if (systemAlerts) policy else AlarmPolicy.OFF
            if (owner != displayedOwner) {
                refreshBackground()
                return
            }
            if (owner != null) {
                if (owner.cameraId == camera.id) CameraObservationService.stopSession(activity, owner)
                refreshBackground()
            } else if (status?.let { DvripFeedback.watch(it, camera.host()) } == true) {
                status?.run { requestRectangleOnScreen(android.graphics.Rect(0, 0, width, height)) }
            } else if (CameraObservationService.launch(activity, camera, alertMode, duration)) {
                Toast.makeText(activity, R.string.events_bg_requested, Toast.LENGTH_SHORT).show()
                close()
            } else {
                Toast.makeText(activity, R.string.events_bg_unavailable, Toast.LENGTH_LONG).show()
            }
        }

        fun alerts() {
            form.addView(
                CheckBox(activity).apply {
                    setText(R.string.events_system_alerts)
                    setOnCheckedChangeListener { _, checked -> systemAlerts = checked }
                },
            )
            form.addView(
                Button(activity).apply {
                    setAllCaps(false)
                    setText(R.string.events_permission)
                    setOnClickListener { notifications.request(activity) }
                },
            )
            muteButton = Button(activity).apply {
                setAllCaps(false)
                setOnClickListener {
                    notifications.silence(camera.id, !notifications.muted(camera.id))
                    refreshBackground()
                }
                form.addView(this)
            }
            form.addView(TextView(activity).apply { setText(R.string.events20_note) })
            backgroundButton =
                Button(activity).apply {
                    setAllCaps(false)
                    setText(R.string.events_bg_start)
                    form.addView(this)
                    setOnClickListener { changeBackground() }
                }
            form.addView(
                Button(activity).apply {
                    setAllCaps(false)
                    setText(R.string.events_reload)
                    setOnClickListener { if (client == null) reloadHistory() }
                },
            )
        }

        fun filters() {
            val kinds = Spinner(activity)
            kinds.adapter =
                ArrayAdapter(
                    activity,
                    android.R.layout.simple_spinner_dropdown_item,
                    listOf(
                        R.string.events_filter_all,
                        R.string.events_human,
                        R.string.events_motion,
                        R.string.events_other,
                        R.string.vision28_tab,
                    ).map {
                        activity.getString(it)
                    },
                )
            kinds.onItemSelectedListener =
                object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(
                        parent: AdapterView<*>?,
                        view: android.view.View?,
                        position: Int,
                        id: Long,
                    ) {
                        phoneOnly = position == AlarmKind.entries.size + 1
                        filterKind = AlarmKind.entries.getOrNull(position - 1)
                        render()
                    }

                    override fun onNothingSelected(parent: AdapterView<*>?) {
                        phoneOnly = false
                        filterKind = null
                        render()
                    }
                }
            form.addView(kinds)
            val channels = Spinner(activity)
            val channelLabels =
                listOf(
                    activity.getString(R.string.events_filter_all_channels),
                    activity.getString(R.string.events_unknown_channel),
                ) +
                    (0..LAST_CHANNEL).map { activity.getString(R.string.channel_number, it) }
            channels.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, channelLabels)
            channels.onItemSelectedListener =
                object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(
                        parent: AdapterView<*>?,
                        view: android.view.View?,
                        position: Int,
                        id: Long,
                    ) {
                        filterChannel =
                            if (position == 0) null else position - 2
                        render()
                    }

                    override fun onNothingSelected(parent: AdapterView<*>?) {
                        filterChannel = null
                        render()
                    }
                }
            form.addView(channels)
        }

        fun historyTools() {
            storage =
                TextView(activity).apply {
                    setText(R.string.events_history_notice)
                    form.addView(this)
                }
            clearButton =
                Button(activity).apply {
                    setAllCaps(false)
                    setText(R.string.events_clear)
                    form.addView(this)
                    setOnClickListener {
                        if (client == null && !closed && !observingCamera()) {
                            clearConsent =
                                AlertDialog
                                    .Builder(activity)
                                    .setMessage(R.string.events_clear_confirm)
                                    .setNegativeButton(android.R.string.cancel, null)
                                    .setPositiveButton(android.R.string.ok) { _, _ ->
                                        if (client == null &&
                                            !closed &&
                                            !observingCamera()
                                        ) {
                                            if (CameraEventStore.delete(activity, camera.id)) {
                                                saved = emptyList()
                                                persist = true
                                                storage?.setText(R.string.events_history_notice)
                                                render()
                                            } else {
                                                storage?.setText(R.string.events_storage_failed)
                                            }
                                        }
                                    }.create()
                                    .also {
                                        it.show()
                                    }
                        }
                    }
                }
        }
    }

    fun show() {
        if (closed || activity.isFinishing) return
        val form = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        form.addView(TextView(activity).apply { setText(R.string.events20_notice) })
        Controls(form).apply {
            preferences()
            alerts()
            filters()
            historyTools()
        }
        reloadHistory()
        status =
            TextView(activity).apply {
                setText(R.string.events_idle)
                DvripFeedback.watch(this, camera.host())
                form.addView(this)
            }
        button =
            Button(activity).apply {
                setAllCaps(false)
                setText(R.string.events_start)
                form.addView(this)
                setOnClickListener { if (client == null) start() else stop() }
            }
        archiveButton =
            Button(activity).apply {
                setAllCaps(false)
                setText(R.string.events_archive)
                form.addView(this)
                setOnClickListener { chooseArchive() }
            }
        history = TextView(activity).apply { setText(R.string.events_empty) }
        render()
        val scroll = ScrollView(activity).apply { addView(history) }
        form.addView(
            scroll,
            LinearLayout.LayoutParams(
                -1,
                (
                    HISTORY_HEIGHT_DP *
                        activity.resources.displayMetrics.density
                ).toInt(),
            ),
        )
        dialog =
            AlertDialog
                .Builder(
                    activity,
                ).setTitle(R.string.events_title)
                .setView(ScrollView(activity).apply { addView(form) })
                .setNegativeButton(android.R.string.cancel, null)
                .create()
                .also {
                    it.setOnDismissListener { close() }
                    it.show()
                }
        refreshBackground()
        main.postDelayed(backgroundRefresh, TICK_MS)
    }

    private fun reloadHistory() {
        val loaded = CameraEventStore.load(activity, camera.id)
        persist = loaded != null
        saved = loaded ?: emptyList()
        storage?.setText(if (persist) R.string.events_history_notice else R.string.events_storage_failed)
        render()
    }

    private fun observingCamera() = CameraObservationService.blocksArchive(camera.id, camera.host())

    private fun refreshBackground() {
        val owner = gate.owner(camera.id, camera.host())
        displayedOwner = owner
        val canStart = gate.canObserve(camera.id, camera.host())
        backgroundButton?.apply {
            isEnabled = client == null && (owner?.cameraId == camera.id || canStart)
            text =
                when {
                    client != null -> activity.getString(R.string.events_bg_start)
                    owner?.cameraId == camera.id -> activity.getString(R.string.events20_stop_session, owner.slot)
                    owner != null -> activity.getString(R.string.events20_host_busy)
                    canStart -> activity.getString(R.string.events_bg_start)
                    else -> activity.getString(R.string.events20_capacity)
                }
        }
        muteButton?.setText(if (notifications.muted(camera.id)) R.string.events20_unmute else R.string.events20_mute)
        if (client == null) button?.isEnabled = canStart
        clearButton?.isEnabled = client == null && owner == null
        archiveButton?.isEnabled = client == null
    }

    private fun chooseArchive() {
        if (closed || client != null) return
        if (persist) reloadHistory()
        val entries =
            AlarmHistory
                .filter(
                    AlarmHistory.retain(saved, System.currentTimeMillis()),
                    filterKind,
                    filterChannel,
                ).filter { !phoneOnly || it.phone != null }.take(MAX_ROWS)
        if (entries.isEmpty()) {
            Toast.makeText(activity, R.string.events_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
        val labels =
            entries.map {
                date.format(Date(it.receivedAtMs)) + " · " + kind(it) + " · " +
                    (
                        it.channel?.let { c ->
                            activity.getString(R.string.channel_number, c)
                        } ?: activity.getString(R.string.events_unknown_channel)
                    )
            }
        archiveChoice?.dismiss()
        archiveChoice =
            AlertDialog
                .Builder(activity)
                .setTitle(R.string.events_archive)
                .setItems(labels.toTypedArray()) { _, index ->
                    confirmArchive(entries[index])
                }.setNegativeButton(android.R.string.cancel, null)
                .create()
                .also {
                    it.show()
                }
    }

    private fun confirmArchive(event: AlarmEvent) {
        if (closed || client != null) return
        val start = ObservationPolicy.archiveStart(event.receivedAtMs, ZoneId.systemDefault()) ?: return
        val second = start.toLocalTime().toSecondOfDay()
        archiveSelection.selected(start.toLocalDate(), event.channel, second)
    }

    private fun start() {
        if (closed || client != null || activity.isFinishing) return
        if (status?.let { DvripFeedback.watch(it, camera.host()) } == true) return
        val lease = gate.tryObserve(camera.id, camera.host()) ?: return
        stopping = false
        val current = DvripLightingClient(activity, camera, false)
        val selectedDuration = duration
        clearButton?.isEnabled = false
        client = current
        refreshBackground()
        status?.setText(R.string.events_connecting)
        button?.setText(R.string.events_stop)
        Thread({
            var message = R.string.events_finished
            try {
                cameraRequest {
                    val login = CameraVault.controlLogin(activity, camera)
                    current.monitorAlarms(
                        login.user,
                        login.password,
                        selectedDuration,
                        object : DvripLightingClient.AlarmListener {
                            override fun ready() {
                                main.post {
                                    if (!closed &&
                                        !stopping &&
                                        client === current
                                    ) {
                                        status?.setText(R.string.events_monitoring)
                                    }
                                }
                            }

                            override fun event(
                                channel: Int?,
                                code: String?,
                                status: String,
                            ) {
                                if (closed || stopping || client !== current) return
                                val event =
                                    journal.record(
                                        channel,
                                        code,
                                        status,
                                        SystemClock.elapsedRealtime(),
                                        System.currentTimeMillis(),
                                    ) ?: return
                                val next = if (persist) CameraEventStore.append(activity, camera.id, event) else null
                                if (next ==
                                    null
                                ) {
                                    persist = false
                                    saved =
                                        AlarmHistory.retain(listOf(event) + saved, System.currentTimeMillis())
                                } else {
                                    saved = next
                                }
                                main.post {
                                    if (closed || stopping || client !== current) return@post
                                    if (!persist) storage?.setText(R.string.events_storage_failed)
                                    if (!refreshPending) {
                                        refreshPending = true
                                        main.postDelayed(refresh, REFRESH_DELAY_MS)
                                    }
                                    val now = SystemClock.elapsedRealtime()
                                    if (alertFilter.admit(event, policy, now) && !notifications.muted(camera.id)) {
                                        if (!systemAlerts ||
                                            !notifications.post(camera.id, event)
                                        ) {
                                            Toast.makeText(activity, kind(event), Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                        },
                    )
                }
            } catch (e: java.io.IOException) {
                message = cameraError(e, R.string.events_failed)
            } finally {
                runCatching { current.close() }
                lease.close()
                val result = message
                main.post {
                    if (!closed && client === current) {
                        client = null
                        status?.let {
                            it.setText(if (stopping) R.string.events_idle else result)
                            if (!stopping && result != R.string.events_finished) DvripFeedback.watch(it, camera.host())
                        }
                        stopping = false
                        button?.setText(R.string.events_start)
                        button?.isEnabled = true
                        clearButton?.isEnabled =
                            true
                        refreshBackground()
                        render()
                    }
                }
            }
        }, "MyICSee-events").start()
    }

    private fun stop() {
        stopping = true
        button?.isEnabled = false
        client?.close()
    }

    private fun kind(event: AlarmEvent) =
        event.phone?.let {
            activity.getString(it.signal.visionTitle()) + " · " + activity.getString(R.string.vision28_lens, it.lens + 1)
        } ?: activity.getString(
            when (event.kind) {
                AlarmKind.HUMAN -> R.string.events_human
                AlarmKind.MOTION -> R.string.events_motion
                AlarmKind.OTHER -> R.string.events_other
            },
        )

    private fun render() {
        if (closed) return
        val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
        val lines =
            AlarmHistory
                .filter(
                    AlarmHistory.retain(saved, System.currentTimeMillis()),
                    filterKind,
                    filterChannel,
                ).filter { !phoneOnly || it.phone != null }.map { event ->
                    val channel =
                        event.channel?.let {
                            activity.getString(R.string.channel_number, it)
                        } ?: activity.getString(R.string.events_unknown_channel)
                    date.format(Date(event.receivedAtMs)) + " · " + channel + " · " + kind(event) + " · " +
                        activity.getString(if (event.active) R.string.events_begin else R.string.events_end)
                }
        history?.text = if (lines.isEmpty()) activity.getString(R.string.events_empty) else lines.joinToString("\n\n")
    }

    override fun close() {
        if (closed) return
        closed = true
        stopping = true
        client?.close()
        client = null
        main.removeCallbacks(refresh)
        main.removeCallbacks(backgroundRefresh)
        clearConsent?.dismiss()
        clearConsent = null
        archiveChoice?.dismiss()
        archiveChoice = null
        backgroundButton = null
        muteButton = null
        archiveButton =
            null
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = null
        status = null
        history = null
        button = null
        storage =
            null
        clearButton = null
    }
}
