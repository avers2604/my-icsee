package myicsee.app.camera

import android.app.Activity
import android.app.DatePickerDialog
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import myicsee.app.R
import myicsee.app.camera.DvripArchiveCatalog.Entry
import myicsee.core.ArchiveBrowse
import myicsee.core.ArchiveCue
import myicsee.core.ArchiveUiPolicy
import myicsee.core.ChannelPolicy
import myicsee.core.ObservationAdmission
import myicsee.core.ThumbnailRequestGate
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private const val THUMB_TTL_MS = 60_000L
private const val STOP_POLL_MS = 150L
private const val STOP_POLLS = 40
private const val FIRST_ARCHIVE_YEAR = 1970
private const val LAST_ARCHIVE_YEAR = 9999
private const val TIMELINE_DP = 200
private const val CARD_PADDING_DP = 12
private const val THUMBNAIL_DP = 180
private val recordingTime = DateTimeFormatter.ofPattern("dd.MM HH:mm:ss", Locale.ROOT)
private val clockTime = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)

private fun stretch() = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)

private fun LinearLayout.archiveButton(
    label: Int,
    action: () -> Unit,
): Button {
    val button = Button(context)
    button.setAllCaps(false)
    button.setText(label)
    button.setOnClickListener { action() }
    addView(button)
    return button
}

private fun LinearLayout.arrow(
    glyph: String,
    description: Int,
    action: () -> Unit,
): Button {
    val button = Button(context)
    button.text = glyph
    button.contentDescription = context.getString(description)
    button.setOnClickListener { action() }
    addView(button)
    return button
}

/** Read-only SD catalogue, one camera-local day, explicit credentials and cancel. */
internal class DvripArchiveDialog(
    activity: Activity,
    camera: CameraProfile,
) : DvripControlDialog(activity, camera, R.string.archive_title, R.string.archive_failed) {
    private var datePicker: DatePickerDialog? = null
    private var date: LocalDate = LocalDate.now()
    private var playback: ArchivePlaybackDialog? = null
    private var segment: ArchiveSegmentDialog? = null
    private var exporter: ArchiveExportDialog? = null
    private var overlap: android.app.AlertDialog? = null
    private val thumbnails = linkedMapOf<ImageView, Bitmap>()
    private val requests = ThumbnailRequestGate()
    private var eventChannel: Int? = null
    private var fromEvent = false

    private var phoneCue: ArchiveCue? = null
    private var offsetSeconds = 0L
    private val cue: ArchiveCue? get() = phoneCue?.corrected(offsetSeconds)
    private val callbacks = Handler(Looper.getMainLooper())

    constructor(
        activity: Activity,
        camera: CameraProfile,
        initialDay: LocalDate,
        channel: Int?,
        second: Int? = null,
    ) : this(activity, camera) {
        phoneCue = second?.let { ArchiveCue(initialDay.atStartOfDay().plusSeconds(it.toLong())) }
        date = initialDay
        eventChannel = channel
        fromEvent = true
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).roundToInt()

    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    fun show() {
        if (!active) return
        val owner = ObservationAdmission.shared.owner(camera.id, camera.host())
        if (owner == null) {
            Search().show(savedLogin)
            return
        }
        val prompt = builder()
            .setMessage(activity.getString(R.string.events20_busy, owner.slot))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.events20_stop_open, null)
            .create()
        replace(prompt)?.setOnClickListener {
            if (owner === ObservationAdmission.shared.owner(camera.id, camera.host())) {
                if (!CameraObservationService.stopSession(activity, owner)) {
                    message(activity.getString(R.string.events_bg_blocking))
                    return@setOnClickListener
                }
            }
            prompt.setMessage(activity.getString(R.string.events20_stopping))
            it.isEnabled = false
            awaitRelease(owner, STOP_POLLS)
        }
    }

    private fun awaitRelease(
        owner: ObservationAdmission.Lease,
        remaining: Int,
    ) {
        if (!active) return
        when {
            ObservationAdmission.shared.owner(camera.id, camera.host()) !== owner -> show()
            remaining <= 0 -> message(activity.getString(R.string.events_bg_blocking))
            else -> callbacks.postDelayed({ awaitRelease(owner, remaining - 1) }, STOP_POLL_MS)
        }
    }

    private inner class Search(
        private val count: Int? = null,
        private val checked: Boolean = false,
        private val preferred: Int = 0,
    ) {
        private val form = column()
        private val channelInfo = TextView(activity)
        private val channels = Spinner(activity)
        private val alternate = CheckBox(activity).apply { setText(R.string.events20_another_channel) }

        private fun acceptChannel(channel: Int): Boolean =
            ArchiveUiPolicy.eventChannelMatches(eventChannel, channel) ||
                (alternate.isChecked && count != null && ChannelPolicy.permits(count, channel))

        fun show(initial: Login) {
            if (fromEvent) addEventNote()
            val mode = loginFields(form, initial)
            dateControls()
            form.addView(mode)
            channelControls()
            val detect = form.archiveButton(R.string.channels_detect) { detectChannels(mode.isChecked) }
            val prompt =
                builder()
                    .setMessage(R.string.archive_consent)
                    .setView(ScrollView(activity).apply { addView(form) })
                    .setPositiveButton(R.string.archive_query, null)
                    .setNegativeButton(android.R.string.cancel, null)
                    .create()
            val query = replace(prompt) ?: return
            DvripFeedback.form(form, camera.host(), query, detect)
            query.setOnClickListener { queryDay(mode.isChecked) }
        }

        private fun addEventNote() {
            val note = phoneCue?.let { activity.getString(R.string.events20_approx, it.start.format(recordingTime)) }
                ?: activity.getString(R.string.events_archive_note)
            val label =
                eventChannel?.let {
                    activity.getString(
                        R.string.event_channel_note,
                        note,
                        activity.getString(R.string.channel_number, it),
                    )
                } ?: note
            form.addView(TextView(activity).apply { text = label })
        }

        private fun dateControls() {
            val row = LinearLayout(activity)
            val pick =
                Button(activity).apply {
                    setAllCaps(false)
                    text = date.toString()
                }

            fun choose(value: LocalDate) {
                date = value
                pick.text = value.toString()
            }
            row.arrow("‹", R.string.archive_previous_day) { choose(ArchiveUiPolicy.shiftDay(date, -1)) }
            row.addView(pick, stretch())
            row.arrow("›", R.string.archive_next_day) { choose(ArchiveUiPolicy.shiftDay(date, 1)) }
            form.addView(row)
            form.archiveButton(R.string.archive_today) { choose(LocalDate.now()) }
            phoneCue?.let { clockControls(it, ::choose) }
            pick.setOnClickListener {
                datePicker =
                    DatePickerDialog(activity, { _, year, month, day ->
                        if (active && year in FIRST_ARCHIVE_YEAR..LAST_ARCHIVE_YEAR) {
                            choose(LocalDate.of(year, month + 1, day))
                        }
                    }, date.year, date.monthValue - 1, date.dayOfMonth).also { it.show() }
            }
        }

        private fun clockControls(base: ArchiveCue, choose: (LocalDate) -> Unit) {
            form.addView(TextView(activity).apply { setText(R.string.events20_correction) })
            val field = EditText(activity).apply {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
                filters = arrayOf(InputFilter.LengthFilter(6))
                setText(offsetSeconds.toString())
                setSelectAllOnFocus(true)
                form.addView(this)
            }
            val info = TextView(activity)
            val actualDay = form.archiveButton(R.string.events20_day) {
                cue?.let { choose(it.event.toLocalDate()) }
            }

            fun update() {
                val target = cue ?: return
                actualDay.visibility =
                    if (target.start.toLocalDate() == target.event.toLocalDate()) View.GONE else View.VISIBLE
                info.text = activity.getString(R.string.events20_corrected, target.start.format(recordingTime))
                info.visibility = if (offsetSeconds == 0L) View.GONE else View.VISIBLE
            }
            fun correct(seconds: Long?) {
                val target = seconds?.let(base::corrected)
                if (seconds == null || target == null) {
                    field.error = activity.getString(R.string.sd22_invalid)
                    return
                }
                field.error = null
                field.setText(seconds.toString())
                offsetSeconds = seconds
                choose(target.start.toLocalDate())
                update()
            }

            val steps = LinearLayout(activity)
            steps.archiveButton(R.string.sd22_back) {
                correct(field.text.toString().toLongOrNull()?.minus(60L))
            }.layoutParams = stretch()
            steps.archiveButton(R.string.sd22_reset) { correct(0L) }.layoutParams = stretch()
            steps.archiveButton(R.string.sd22_forward) {
                correct(field.text.toString().toLongOrNull()?.plus(60L))
            }.layoutParams = stretch()
            form.addView(steps)
            form.archiveButton(R.string.events20_correct) { correct(field.text.toString().toLongOrNull()) }
            form.addView(info)
            update()
        }

        private fun channelControls() {
            channelInfo.text =
                when {
                    count != null -> activity.getString(R.string.channels_reported, count)
                    checked -> activity.getString(R.string.channels_unknown)
                    else -> activity.getString(R.string.channels_hint)
                }
            form.addView(channelInfo)
            val labels = Array(count ?: 1) { activity.getString(R.string.channel_number, it) }
            channels.adapter =
                ArrayAdapter(activity, android.R.layout.simple_spinner_item, labels).apply {
                    setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                }
            form.addView(channels)
            if (eventChannel != null && (count ?: 0) > 1) form.addView(alternate)
            val selected = eventChannel?.takeIf { it in labels.indices } ?: preferred
            if (selected in labels.indices) channels.setSelection(selected)
        }

        private fun detectChannels(compatible: Boolean) {
            val login = takeLogin(compatible) ?: return
            val selected = channels.selectedItemPosition
            val chosen = date
            execute("channels", login, R.string.channels_loading, { client ->
                client.selectArchive(login.user, login.password, chosen) { observed, check ->
                    if ((eventChannel ?: 0) >= (observed ?: 1)) throw DvripLightingClient.ChannelUnavailable()
                    decide(check, R.string.archive_loading) { submit ->
                        Search(observed, true, selected).selectDetected(chosen, submit)
                    }
                }
            }) { result ->
                Results(chosen, result.channel, result.entries, login, result.count).show()
            }
        }

        private fun selectDetected(
            day: LocalDate,
            submit: (Int) -> Unit,
        ) {
            if (fromEvent) addEventNote()
            channelControls()
            val picker =
                builder()
                    .setMessage(activity.sessionPrompt(day.toString()))
                    .setView(ScrollView(activity).apply { addView(form) })
                    .setPositiveButton(R.string.archive_query, null)
                    .setNegativeButton(android.R.string.cancel, null)
                    .create()
            replace(picker)?.setOnClickListener {
                val channel = channels.selectedItemPosition
                if (acceptChannel(channel)) {
                    submit(channel)
                } else {
                    channelInfo.setText(R.string.events20_mismatch)
                }
            }
        }

        private fun queryDay(compatible: Boolean) {
            val channel = channels.selectedItemPosition
            val channelError =
                when {
                    !fromEvent -> null
                    (eventChannel ?: 0) != 0 && count == null -> R.string.events_archive_detect
                    !acceptChannel(channel) -> R.string.events20_mismatch
                    else -> null
                }
            if (channelError != null) {
                channelInfo.setText(channelError)
                return
            }
            val login = takeLogin(compatible) ?: return
            val chosen = date
            execute("archive", login, R.string.archive_loading, {
                it.archive(login.user, login.password, chosen, channel)
            }) { result ->
                Results(chosen, channel, result, login, count).show()
            }
        }
    }

    private inner class Results(
        private val day: LocalDate,
        private val channel: Int,
        private val result: DvripArchiveCatalog,
        private val login: Login,
        private val count: Int?,
    ) {
        private val entries = result.entries()
        private val form = column()

        fun show() {
            form.addView(TextView(activity).apply { text = summary() })
            form.archiveButton(R.string.archive_change_day) {
                if (active) {
                    clearThumbnails()
                    date = day
                    Search(count, count != null, channel).show(login)
                }
            }
            if (!login.compatible) form.archiveButton(R.string.archive_thumbnail_clear) { clearThumbnails() }
            val jump = addTimeline()
            addPages(jump?.matches?.firstOrNull() ?: 0)
            replace(
                builder()
                    .setView(ScrollView(activity).apply { addView(form) })
                    .setPositiveButton(android.R.string.ok, null)
                    .create(),
            )
            if (!login.compatible && jump != null && jump.matches.isNotEmpty()) {
                select(jump.matches.toIntArray(), jump.second)
            }
        }

        private fun summary() =
            activity.getString(
                R.string.archive_summary,
                day,
                activity.getString(R.string.channel_number, channel),
                activity.getString(R.string.archive_count, entries.size),
                activity.getString(if (result.partial()) R.string.archive_partial else R.string.archive_bounded),
                activity.getString(
                    if (login.compatible) R.string.archive_play_classic_only else R.string.archive_play_hint,
                ),
            )

        private fun addTimeline(): ArchiveCue.Jump? {
            val timeline = ArchiveDayTimeline(activity, day, entries)
            val jump = cue?.let { timeline.highlight(it) }
            if (jump != null) addJump(jump, timeline)
            if (!login.compatible && entries.isNotEmpty()) timeSearch(timeline)
            val tools = LinearLayout(activity)

            fun tool(
                label: Int,
                action: () -> Unit,
            ) {
                tools.archiveButton(label, action).layoutParams = stretch()
            }
            tool(R.string.archive_timeline_back) { timeline.page(-1) }
            tool(R.string.archive_timeline_zoom_out) { timeline.zoom(-1) }
            tool(R.string.archive_timeline_zoom_in) { timeline.zoom(1) }
            tool(R.string.archive_timeline_forward) { timeline.page(1) }
            form.addView(tools)
            if (!login.compatible) timeline.setSelection(::select)
            form.addView(timeline, LayoutParams(LayoutParams.MATCH_PARENT, dp(TIMELINE_DP)))
            return jump
        }

        private fun addJump(jump: ArchiveCue.Jump, timeline: ArchiveDayTimeline) {
            val label = LocalTime.ofSecondOfDay(jump.second.toLong()).format(clockTime)
            if (jump.matches.isEmpty()) {
                form.addView(TextView(activity).apply { text = activity.getString(R.string.events20_gap, label) })
                if (!login.compatible) offerNearby(form, timeline, jump.second, timeline.search(jump.second))
            } else if (!login.compatible) {
                form.archiveButton(R.string.events20_jump) {
                    select(jump.matches.toIntArray(), jump.second)
                }.text = activity.getString(R.string.events20_jump, label)
            }
            val target = cue ?: return
            val nextDay = target.event.toLocalDate()
            if (day != nextDay) {
                form.archiveButton(R.string.events20_day) {
                    clearThumbnails()
                    date = nextDay
                    Search(count, count != null, channel).show(login)
                }
            }
        }

        private fun timeSearch(timeline: ArchiveDayTimeline) {
            val row = LinearLayout(activity)
            val field = EditText(activity).apply {
                inputType = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
                imeOptions = EditorInfo.IME_ACTION_SEARCH
                setSingleLine(true)
                setHint(R.string.sd22_hint)
                id = View.generateViewId()
                setSelectAllOnFocus(true)
            }
            form.addView(TextView(activity).apply {
                setText(R.string.sd22_time)
                labelFor = field.id
            })
            row.addView(field, stretch())
            val nearby = column()
            field.doAfterTextChanged { nearby.removeAllViews() }

            fun find() {
                if (!active) return
                val second = ArchiveTimeSearch.parse(field.text.toString())
                if (second == null) {
                    field.error = activity.getString(R.string.sd22_error)
                    return
                }
                activity.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(field.windowToken, 0)
                field.clearFocus()
                nearby.removeAllViews()
                val choices = timeline.search(second)
                timeline.focusSecond(second)
                val match = choices.singleOrNull { it.second == second }
                if (match != null) {
                    select(match.matches.toIntArray(), second)
                } else {
                    val label = LocalTime.ofSecondOfDay(second.toLong()).format(clockTime)
                    nearby.addView(TextView(activity).apply {
                        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                        text = activity.getString(R.string.sd22_gap, label)
                    })
                    offerNearby(nearby, timeline, second, choices)
                }
            }

            field.setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_SEARCH) {
                    find()
                    true
                } else {
                    false
                }
            }
            row.archiveButton(R.string.sd22_search, ::find)
            form.addView(row)
            form.addView(nearby)
        }

        private fun offerNearby(
            parent: LinearLayout,
            timeline: ArchiveDayTimeline,
            second: Int,
            choices: List<ArchiveCue.Jump>,
        ) {
            for (choice in choices) {
                val label = if (choice.second < second) R.string.sd22_before else R.string.sd22_after
                val time = LocalTime.ofSecondOfDay(choice.second.toLong()).format(clockTime)
                parent.archiveButton(label) {
                    timeline.focusSecond(choice.second)
                    select(choice.matches.toIntArray(), choice.second)
                }.text = activity.getString(label, time)
            }
        }

        private fun source(entry: Entry) = ArchiveSource(camera, login.user, login.password, channel, day, entry)

        private fun select(
            indices: IntArray,
            second: Int,
        ) {
            if (!active || indices.isEmpty()) return
            if (indices.size == 1) {
                openAt(source(entries[indices.first()]), second)
                return
            }
            overlap?.dismiss()
            val options =
                Array(indices.size) { position ->
                    val item = entries[indices[position]]
                    "${item.begin.format(clockTime)} – ${item.end.format(clockTime)} · ${item.codec}"
                }
            overlap =
                builder()
                    .setTitle(R.string.archive_timeline_overlap)
                    .setItems(options) { _, i -> openAt(source(entries[indices[i]]), second) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
        }

        private fun addPages(initialIndex: Int) {
            val pager = LinearLayout(activity)
            form.addView(pager)
            val rows = column()
            form.addView(rows)
            val pageInfo = TextView(activity).apply { gravity = Gravity.CENTER }
            val pages = ArchiveUiPolicy.pages(entries.size)
            var page = 0
            lateinit var previous: Button
            lateinit var next: Button

            fun render(index: Int) {
                if (index !in 0 until pages) return
                page = index
                clearThumbnails()
                rows.removeAllViews()
                pageInfo.text = activity.getString(R.string.archive_page, page + 1, pages)
                previous.isEnabled = page > 0
                next.isEnabled = page + 1 < pages
                for (i in ArchiveUiPolicy.indices(entries.size, page)) addEntry(rows, entries[i])
            }
            previous = pager.arrow("‹", R.string.archive_previous_page) { render(page - 1) }
            pager.addView(pageInfo, stretch())
            next = pager.arrow("›", R.string.archive_next_page) { render(page + 1) }
            render(initialIndex / ArchiveUiPolicy.PAGE_SIZE)
        }

        private fun addEntry(
            rows: LinearLayout,
            entry: Entry,
        ) {
            val card = column()
            val pad = dp(CARD_PADDING_DP)
            card.setPadding(pad, pad, pad, pad)
            card.background =
                GradientDrawable().apply {
                    setColor(0xff22303e.toInt())
                    cornerRadius = pad.toFloat()
                }
            val layout = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            layout.bottomMargin = pad
            rows.addView(card, layout)
            val label = TextView(activity)
            label.text = details(entry)
            label.setPadding(0, 0, 0, pad)
            label.setTextColor(0xffe2e9f2.toInt())
            card.addView(label)
            if (login.compatible) return
            val thumb =
                ImageView(activity).apply {
                    adjustViewBounds = true
                    maxHeight = dp(THUMBNAIL_DP)
                    visibility = View.GONE
                    contentDescription = activity.getString(R.string.archive_thumbnail_action)
                }
            card.addView(thumb)
            card.archiveButton(R.string.archive_thumbnail_action) { requestThumbnail(source(entry), thumb) }
            card.archiveButton(R.string.archive_choose_fragment) { openAt(source(entry), -1) }
        }

        private fun details(entry: Entry): String {
            val size =
                entry.bytes?.let { Formatter.formatFileSize(activity, it) }
                    ?: activity.getString(R.string.camera_dvrip_unknown)
            return activity.getString(
                R.string.archive_entry_details,
                entry.begin.format(recordingTime),
                entry.end.format(recordingTime),
                entry.codec.uppercase(Locale.ROOT),
                size,
                activity.getString(R.string.archive_duration, Duration.between(entry.begin, entry.end).seconds),
            )
        }
    }

    private fun closeMedia() {
        requests.invalidate()
        playback?.close()
        playback = null
        segment?.close()
        segment = null
        exporter?.close()
        exporter = null
    }

    private fun openAt(
        source: ArchiveSource,
        second: Int,
    ) {
        if (!active) return
        closeMedia()
        val midnight = source.day.atStartOfDay()
        val start = maxOf(source.entry.begin, midnight)
        val offset = Duration.between(start, midnight.plusSeconds(second.toLong())).seconds.coerceAtLeast(0)
        openSegment(source, offset.toInt())
    }

    private fun openSegment(
        source: ArchiveSource,
        offset: Int,
    ) {
        if (!active) return
        segment =
            ArchiveSegmentDialog(
                activity,
                source,
                offset,
                { start, speed ->
                    if (active) {
                        playback =
                            ArchivePlaybackDialog(activity, source, start, speed) { next ->
                                openSegment(source, next)
                            }.also { it.show() }
                    }
                },
                { start, seconds ->
                    if (active) exporter = ArchiveExportDialog(activity, source, start, seconds).also { it.show() }
                },
            ).also { it.show() }
    }

    private fun full(view: ImageView) = view !in thumbnails && thumbnails.size >= ArchiveBrowse.THUMBNAIL_COUNT

    private fun requestThumbnail(
        source: ArchiveSource,
        view: ImageView,
    ) {
        if (!active) return
        if (full(view)) {
            Toast.makeText(activity, R.string.archive_thumbnail_limit, Toast.LENGTH_SHORT).show()
            return
        }
        closeMedia()
        val ticket = requests.begin()
        exporter =
            ArchiveExportDialog(activity, source, 0) { bitmap ->
                val fits = bitmap.allocationByteCount <= ArchiveBrowse.THUMBNAIL_ALLOCATION_BYTES && !full(view)
                if (requests.complete(ticket) && active && fits) {
                    val previous = thumbnails.put(view, bitmap)
                    view.setImageBitmap(bitmap)
                    view.visibility = View.VISIBLE
                    previous?.recycle()
                    callbacks.postDelayed({
                        if (thumbnails[view] === bitmap) {
                            thumbnails.remove(view)
                            view.setImageDrawable(null)
                            view.visibility = View.GONE
                            bitmap.recycle()
                        }
                    }, THUMB_TTL_MS)
                } else {
                    bitmap.recycle()
                }
            }.also { it.show() }
    }

    private fun clearThumbnails() {
        if (requests.invalidate()) {
            exporter?.close()
            exporter = null
        }
        for ((view, bitmap) in thumbnails) {
            view.setImageDrawable(null)
            view.visibility = View.GONE
            bitmap.recycle()
        }
        thumbnails.clear()
    }

    override fun close() {
        callbacks.removeCallbacksAndMessages(null)
        super.close()
        clearThumbnails()
        closeMedia()
        overlap?.dismiss()
        overlap = null
        datePicker?.dismiss()
        datePicker = null
    }
}
