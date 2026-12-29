package myicsee.app.camera

import android.app.Activity
import android.app.DatePickerDialog
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import myicsee.app.R
import myicsee.app.camera.DvripArchiveCatalog.Entry
import myicsee.core.ArchiveBrowse
import myicsee.core.ArchiveUiPolicy
import myicsee.core.ThumbnailRequestGate
import java.time.Duration
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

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

    constructor(activity: Activity, camera: CameraProfile, initialDay: LocalDate, channel: Int?) :
        this(activity, camera) {
        date = initialDay
        eventChannel = channel
        fromEvent = true
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).roundToInt()

    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    fun show() {
        if (!active) return
        Search().show(savedLogin)
    }

    private inner class Search(
        private val count: Int? = null,
        private val checked: Boolean = false,
        private val preferred: Int = 0,
    ) {
        private val form = column()
        private val channelInfo = TextView(activity)
        private val channels = Spinner(activity)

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
            val note = activity.getString(R.string.events_archive_note)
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
            pick.setOnClickListener {
                datePicker =
                    DatePickerDialog(activity, { _, year, month, day ->
                        if (active && year in FIRST_ARCHIVE_YEAR..LAST_ARCHIVE_YEAR) {
                            choose(LocalDate.of(year, month + 1, day))
                        }
                    }, date.year, date.monthValue - 1, date.dayOfMonth).also { it.show() }
            }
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
                if (ArchiveUiPolicy.eventChannelMatches(eventChannel, channel)) {
                    submit(channel)
                } else {
                    channelInfo.setText(R.string.archive_event_channel_mismatch)
                }
            }
        }

        private fun queryDay(compatible: Boolean) {
            val channel = channels.selectedItemPosition
            val channelError =
                when {
                    !fromEvent -> null
                    (eventChannel ?: 0) != 0 && count == null -> R.string.events_archive_detect
                    !ArchiveUiPolicy.eventChannelMatches(
                        eventChannel,
                        channel,
                    ) -> R.string.archive_event_channel_mismatch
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
            addTimeline()
            addPages()
            replace(
                builder()
                    .setView(ScrollView(activity).apply { addView(form) })
                    .setPositiveButton(android.R.string.ok, null)
                    .create(),
            )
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

        private fun addTimeline() {
            val timeline = ArchiveDayTimeline(activity, day, entries)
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

        private fun addPages() {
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
            render(0)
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
                source.day,
                source.entry,
                offset,
                { start, speed ->
                    if (active) {
                        playback =
                            ArchivePlaybackDialog(activity, source, start, speed) { next ->
                                openSegment(source, next)
                            }.also { it.show() }
                    }
                },
                { start ->
                    if (active) exporter = ArchiveExportDialog(activity, source, start).also { it.show() }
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
        super.close()
        clearThumbnails()
        closeMedia()
        overlap?.dismiss()
        overlap = null
        datePicker?.dismiss()
        datePicker = null
    }
}
