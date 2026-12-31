package myicsee.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myicsee.app.camera.CameraEventStore
import myicsee.app.camera.CameraObservationService
import myicsee.app.camera.EventArchiveLink
import myicsee.app.camera.SavedCamera
import myicsee.app.camera.visionTitle
import myicsee.core.AlarmEvent
import myicsee.core.AlarmKind
import myicsee.core.ObservationPolicy
import myicsee.core.PersonEpisode
import myicsee.core.PersonEpisodes
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private const val ARROW_SIZE = 18
private const val CARET_ANGLE = 90f

internal data class FeedEntry(
    val camera: SavedCamera,
    val event: AlarmEvent,
    val episode: PersonEpisode? = null,
) {
    /** Another physical address has its own channel numbering, even when both devices use DVR-IP. */
    fun otherViews(saved: List<SavedCamera>): List<FeedEntry> =
        saved.asSequence()
            .filter { it.id != camera.id && it.name != null && it.host != null && it.host != camera.host }
            .distinctBy { it.host }
            .map { FeedEntry(it, event.copy(channel = null)) }
            .toList()

    fun localDay(zone: ZoneId): LocalDate = Instant.ofEpochMilli(event.receivedAtMs).atZone(zone).toLocalDate()
}

internal data class EventFeed(
    val entries: List<FeedEntry>,
    val partial: Boolean,
) {
    fun episodes(): EventFeed {
        val people =
            entries.groupBy { it.camera.id }.values.flatMap { signals ->
                val camera = signals.first().camera
                PersonEpisodes.summarize(signals.map { it.event }).map { FeedEntry(camera, it.start, it) }
            }
        return EventFeed(people, partial)
    }

    fun filtered(
        cameraId: String?,
        kind: AlarmKind?,
        zone: ZoneId,
    ): Map<LocalDate, List<FeedEntry>> {
        val scope = if (cameraId == null) this else copy(entries = entries.filter { it.camera.id == cameraId })
        val visible = if (kind == AlarmKind.HUMAN) scope.episodes() else scope
        return visible.grouped(kind, zone)
    }

    fun grouped(
        kind: AlarmKind?,
        zone: ZoneId,
    ) = entries
        .asSequence()
        .filter { kind == null || it.event.kind == kind }
        .sortedByDescending { it.event.receivedAtMs }
        .groupBy { it.localDay(zone) }
}

@Composable
internal fun EventScreen(
    saved: List<SavedCamera>,
    revision: Int,
    cameras: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext
    // Keep filters and scroll position while a manual refresh reads the same devices.
    var feed by remember(saved) { mutableStateOf<EventFeed?>(null) }
    var refreshing by remember(saved, revision) { mutableStateOf(true) }
    val journalRevision by CameraEventStore.revision.collectAsStateWithLifecycle()
    LaunchedEffect(saved, revision, journalRevision) {
        val firstRead = feed == null
        feed =
            withContext(Dispatchers.IO) {
                var partial = false
                val entries = mutableListOf<FeedEntry>()
                for (record in saved) {
                    ensureActive()
                    val history =
                        if (record.name != null) CameraEventStore.load(app, record.id, firstRead) else null
                    if (history == null) {
                        partial = true
                    } else {
                        history.forEach { entries += FeedEntry(record, it) }
                    }
                }
                EventFeed(entries, partial)
            }
        refreshing = false
    }
    val current = feed
    if (current == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    if (refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
    Timeline(current, cameras, saved) { item ->
        // The private archive screen still asks before any request or observation handoff.
        EventArchiveLink.intent(context, item.camera.id, item.event)?.let { context.startActivity(it) }
    }
}

@Composable
private fun RunningObservers(saved: List<SavedCamera>) {
    val context = LocalContext.current
    val running by CameraObservationService.running.collectAsStateWithLifecycle()
    for (camera in saved) {
        val owner = running[camera.id] ?: continue
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
            Text(
                stringResource(R.string.events20_active, owner.slot, camera.name.orEmpty()),
                Modifier.weight(1f).padding(start = 8.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge,
            )
            val stopLabel = stringResource(R.string.feed21_stop, camera.name.orEmpty())
            TextButton(
                onClick = { CameraObservationService.stopSession(context, owner) },
                modifier = Modifier.semantics { contentDescription = stopLabel },
            ) {
                Text(stringResource(R.string.events_stop))
            }
        }
    }
}

/** The New tab is a view of individual signals, independent of the People episode summary. */
internal enum class FeedTab(val label: Int, val kind: AlarmKind? = null) {
    ALL(R.string.feed_all),
    NEW(R.string.feed21_unread),
    PEOPLE(R.string.feed_people, AlarmKind.HUMAN),
    MOTION(R.string.feed_motion, AlarmKind.MOTION),
    OTHER(R.string.feed_other, AlarmKind.OTHER),
    PHONE(R.string.vision28_tab),
}

internal fun EventFeed.forTab(
    tab: FeedTab,
    cameraId: String?,
    zone: ZoneId,
): Map<LocalDate, List<FeedEntry>> {
    val source = when (tab) {
        FeedTab.NEW -> copy(entries = entries.filterNot { it.event.reviewed })
        FeedTab.PHONE -> copy(entries = entries.filter { it.event.phone != null })
        else -> this
    }
    return source.filtered(cameraId, tab.kind, zone)
}

/** Counts describe the result of changing just that filter. Group episodes before choosing
 * a date so a person spanning midnight is counted once, on the day the episode began. */
internal data class EventResults(
    val rows: Map<LocalDate, List<FeedEntry>>,
    val byDay: Map<LocalDate, Int>,
    val byCamera: Map<String, Int>,
    val unread: Int,
)

internal fun EventFeed.results(
    tab: FeedTab,
    cameraId: String?,
    day: LocalDate?,
    zone: ZoneId,
): EventResults {
    val allDays = forTab(tab, null, zone)
    val allCameras = if (day == null) allDays else allDays.filterKeys { it == day }
    val counts = allCameras.values.asSequence().flatten().groupingBy { it.camera.id }.eachCount()
    val matching = if (cameraId == null) allDays else allDays.mapValues { (_, rows) ->
        rows.filter { it.camera.id == cameraId }
    }
    val visible = matching.filter { (date, rows) -> rows.isNotEmpty() && (day == null || date == day) }
    val unread = entries.count {
        !it.event.reviewed && (cameraId == null || it.camera.id == cameraId) &&
            (day == null || it.localDay(zone) == day)
    }
    // Keep dates with zero matches selectable even when another filter is active.
    val days = entries.mapTo(mutableSetOf()) { it.localDay(zone) }
    if (day != null) days.add(day)
    return EventResults(visible, days.sortedDescending().associateWith { matching[it].orEmpty().size }, counts, unread)
}

/** A different camera, channel or edge at the same instant is a distinct event.
 * Identical repeated alerts are possible, so tie-break them without using a row's position in the feed.
 */
internal fun feedKeys(rows: List<FeedEntry>): List<String> {
    val occurrences = mutableMapOf<String, Int>()
    return rows.map { row ->
        val event = row.event
        val id = "${row.camera.id}|${event.receivedAtMs}|${event.channel}|${event.kind}|${event.active}|${event.phone}"
        val n = occurrences.getOrDefault(id, 0)
        occurrences[id] = n + 1
        "$id|$n"
    }
}

@Composable
internal fun Timeline(
    feed: EventFeed,
    cameras: () -> Unit,
    saved: List<SavedCamera>,
    archive: (FeedEntry) -> Unit,
) {
    val zone = ZoneId.systemDefault()
    val locale = LocalConfiguration.current.locales[0]
    val dates = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
    val sources = remember(saved, feed) {
        (saved + feed.entries.map { it.camera }).filter { it.name != null }.distinctBy { it.id }
    }
    var tab by rememberSaveable { mutableStateOf(FeedTab.ALL) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = sources.firstOrNull { it.id == selectedId }
    var selectedDay by rememberSaveable { mutableStateOf<Long?>(null) }
    val chosenDay = selectedDay?.let { LocalDate.ofEpochDay(it) }
    val filtered = camera != null || tab != FeedTab.ALL || chosenDay != null
    var selection by remember(saved) { mutableStateOf<FeedEntry?>(null) }
    val running by CameraObservationService.running.collectAsStateWithLifecycle()
    val results = remember(feed, tab, zone, camera, chosenDay) { feed.results(tab, camera?.id, chosenDay, zone) }
    val grouped = results.rows
    val identities = remember(grouped) { grouped.mapValues { feedKeys(it.value) } }
    val reset = {
        tab = FeedTab.ALL
        selectedId = null
        selectedDay = null
    }
    key(tab, camera?.id, selectedDay) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            if (running.isNotEmpty()) item(key = "running") { RunningObservers(saved) }
            if (feed.entries.isNotEmpty()) {
                item(key = "source") {
                    SourceFilter(
                        sources, camera, chosenDay, tab, results, filtered, reset,
                        select = { selectedId = it?.id },
                        selectDay = { selectedDay = it?.toEpochDay() },
                    )
                }
                item(key = "types") { TimelineFilters(tab, results.unread) { tab = it } }
            }
            if (feed.partial && feed.entries.isNotEmpty()) {
                item(key = "partial") {
                    Text(
                        stringResource(R.string.feed_failed),
                        Modifier.padding(vertical = 8.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (feed.entries.isEmpty()) {
                item(key = "empty") {
                    val (title, hint) = when {
                        feed.partial -> R.string.feed21_failed to R.string.feed21_failure_hint
                        saved.isEmpty() -> R.string.feed21_no_camera to R.string.feed21_empty_add
                        running.isNotEmpty() -> R.string.feed21_live_wait to R.string.feed21_live_detail
                        else -> R.string.feed_none to R.string.feed21_empty_watch
                    }
                    EmptyTimeline(title, hint, R.string.feed_view, cameras)
                    if (filtered) {
                        TextButton(onClick = reset, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.feed_source_reset))
                        }
                    }
                }
            } else if (grouped.isEmpty()) {
                item(key = "empty-filter") {
                    val title = if (tab == FeedTab.NEW) R.string.feed21_all_read else R.string.feed21_no_matches
                    EmptyTimeline(title, R.string.feed23_empty, R.string.feed_source_reset, reset)
                }
            }
            grouped.forEach { (day, rows) ->
                item(key = "date-$day") { EventDate(day, dates, rows.size) }
                val keys = identities.getValue(day)
                itemsIndexed(rows, key = { index, _ -> keys[index] }) { _, row ->
                    EventCard(row, zone, select = { selection = row }, open = { archive(row) })
                }
            }
        }
    }
    selection?.let { row ->
        EventArchive(row, saved, { selection = null }) { target ->
            selection = null
            archive(target)
        }
    }
}

@Composable
private fun EmptyTimeline(
    title: Int,
    hint: Int?,
    action: Int,
    click: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(vertical = 30.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(shape = CircleShape, color = scheme.primaryContainer) {
            Box(Modifier.size(68.dp), contentAlignment = Alignment.Center) {
                Glyph(R.drawable.ic_events, size = 30, color = scheme.onPrimaryContainer)
            }
        }
        Text(stringResource(title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        if (hint != null) {
            Text(
                stringResource(hint),
                color = scheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        FilledTonalButton(onClick = click, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(action))
        }
    }
}

@Composable
private fun TimelineFilters(
    tab: FeedTab,
    unread: Int,
    select: (FeedTab) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalConfiguration.current.screenWidthDp < 420 && LocalDensity.current.fontScale <= 1.15f
    // Start at the selected filter if large text pushes it outside the viewport.
    val state = rememberLazyListState(initialFirstVisibleItemIndex = tab.ordinal)
    LazyRow(
        Modifier.fillMaxWidth().selectableGroup(),
        state = state,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 5.dp),
    ) {
        items(FeedTab.entries, key = { it.name }) { item ->
            val selected = tab == item
            Box(
                Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp)
                    .selectable(selected, role = Role.RadioButton) { select(item) },
                contentAlignment = Alignment.Center,
            ) {
                val label = if (item == FeedTab.NEW && unread > 0) {
                    stringResource(R.string.feed21_unread_count, unread)
                } else stringResource(item.label)
                Text(
                    label,
                    Modifier.background(if (selected) colors.primary else colors.surface, CircleShape)
                        .padding(horizontal = if (compact) 8.dp else 13.dp, vertical = 8.dp),
                    color = if (selected) colors.onPrimary else colors.onSurfaceVariant,
                    style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun SourceFilter(
    sources: List<SavedCamera>,
    camera: SavedCamera?,
    day: LocalDate?,
    tab: FeedTab,
    results: EventResults,
    filtered: Boolean,
    reset: () -> Unit,
    select: (SavedCamera?) -> Unit,
    selectDay: (LocalDate?) -> Unit,
) {
    val stacked = LocalConfiguration.current.screenWidthDp < 350 || LocalDensity.current.fontScale > 1.15f
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            if (sources.size > 1 || camera != null) {
                SourceMenu(sources, camera, results.byCamera, select)
            } else {
                Text(
                    sources.firstOrNull()?.name.orEmpty(),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!stacked) DayMenu(day, results.byDay, selectDay)
        if (filtered) {
            IconButton(onClick = reset, modifier = Modifier.size(48.dp)) {
                Glyph(R.drawable.ic_close, stringResource(R.string.feed_source_reset), 19)
            }
        }
    }
    if (stacked) DayMenu(day, results.byDay, selectDay)
    if (tab == FeedTab.PEOPLE) {
        Text(
            stringResource(if (day == null) R.string.feed21_episodes else R.string.feed23_episodes),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun DayMenu(
    selected: LocalDate?,
    counts: Map<LocalDate, Int>,
    select: (LocalDate?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]
    val shortDate = remember(locale) { DateTimeFormatter.ofPattern("d MMM", locale) }
    val today = LocalDate.now()
    val all = stringResource(R.string.feed21_recent)
    val now = stringResource(R.string.feed_today)
    val yesterday = stringResource(R.string.feed_yesterday)
    fun label(date: LocalDate?) = when (date) {
        null -> all
        today -> now
        today.minusDays(1) -> yesterday
        else -> shortDate.format(date)
    }
    Box {
        TextButton(onClick = { expanded = true }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(label(selected))
            Box(Modifier.rotate(CARET_ANGLE)) {
                Glyph(R.drawable.ic_right, stringResource(R.string.feed23_pick_day), ARROW_SIZE)
            }
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            val choices = listOf(null) + counts.keys
            choices.forEach { date ->
                val count = if (date == null) counts.values.sum() else counts.getValue(date)
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.ai_summary_day, label(date), count)) },
                    trailingIcon = if (date == selected) {
                        { Glyph(R.drawable.ic_done, stringResource(R.string.feed23_selected)) }
                    } else null,
                    onClick = {
                        expanded = false
                        select(date)
                    },
                )
            }
        }
    }
}

@Composable
private fun SourceMenu(
    sources: List<SavedCamera>,
    camera: SavedCamera?,
    counts: Map<String, Int>,
    select: (SavedCamera?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val all = stringResource(R.string.feed_sources_all)
    TextButton(onClick = { expanded = true }, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(camera?.name ?: all, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.rotate(CARET_ANGLE)) {
            Glyph(R.drawable.ic_right, stringResource(R.string.feed_source_choose), ARROW_SIZE)
        }
    }
    DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
        val choices = listOf(null) + sources
        choices.forEach { source ->
            DropdownMenuItem(
                text = {
                    Column {
                        val count = if (source == null) counts.values.sum() else counts[source.id] ?: 0
                        Text(stringResource(R.string.ai_summary_day, source?.name ?: all, count))
                        if (source?.host != null && source.host != source.name) {
                            Text(source.host, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                },
                trailingIcon =
                    if (source == camera) {
                        { Glyph(R.drawable.ic_done, stringResource(R.string.feed23_selected), color = MaterialTheme.colorScheme.primary) }
                    } else {
                        null
                    },
                onClick = {
                    expanded = false
                    select(source)
                },
            )
        }
    }
}

@Composable
private fun EventDate(
    day: LocalDate,
    dates: DateTimeFormatter,
    count: Int,
) {
    val today = LocalDate.now()
    val title =
        when (day) {
            today -> stringResource(R.string.feed_today)
            today.minusDays(1) -> stringResource(R.string.feed_yesterday)
            else -> dates.format(day)
        }
    Text(
        stringResource(R.string.ai_summary_day, title, count),
        Modifier.padding(top = 12.dp, bottom = 6.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
}

private fun FeedEntry.title(): Int = event.phone?.signal?.visionTitle() ?: when (event.kind) {
    AlarmKind.HUMAN -> R.string.feed_person
    AlarmKind.MOTION -> R.string.feed_motion
    AlarmKind.OTHER -> R.string.feed_other_alarm
}

@Composable
private fun SignalIcon(event: AlarmEvent) {
    val scheme = MaterialTheme.colorScheme
    val badge = when {
        !event.active -> scheme.surfaceVariant
        event.kind == AlarmKind.HUMAN -> scheme.primaryContainer
        event.kind == AlarmKind.MOTION -> scheme.secondaryContainer
        else -> scheme.surfaceContainerHighest
    }
    val tint = when {
        !event.active -> scheme.onSurfaceVariant
        event.kind == AlarmKind.HUMAN -> scheme.onPrimaryContainer
        event.kind == AlarmKind.MOTION -> scheme.onSecondaryContainer
        else -> scheme.onSurfaceVariant
    }
    val icon = when (event.kind) {
        AlarmKind.HUMAN -> R.drawable.ic_person
        AlarmKind.MOTION -> R.drawable.ic_motion
        AlarmKind.OTHER -> R.drawable.ic_events
    }
    Box(Modifier.size(40.dp)) {
        Box(Modifier.size(40.dp).background(badge, CircleShape), contentAlignment = Alignment.Center) {
            Glyph(icon, size = 22, color = tint)
        }
        val state = if (event.reviewed) R.string.events20_read else R.string.feed21_unreviewed
        val description = stringResource(state)
        Box(
            Modifier.align(Alignment.TopEnd).background(scheme.surface, CircleShape)
                .padding(2.dp).semantics { stateDescription = description },
        ) {
            if (event.reviewed) {
                Glyph(R.drawable.ic_done, size = 14, color = scheme.onSurfaceVariant)
            } else {
                Box(Modifier.size(9.dp).background(scheme.primary, CircleShape))
            }
        }
    }
}

@Composable
private fun EventCard(
    row: FeedEntry,
    zone: ZoneId,
    select: () -> Unit,
    open: () -> Unit,
) {
    val event = row.event
    val scheme = MaterialTheme.colorScheme
    val clock = remember(zone) { DateTimeFormatter.ofPattern("HH:mm:ss").withZone(zone) }
    val time = clock.format(Instant.ofEpochMilli(event.receivedAtMs))
    val largeType = LocalDensity.current.fontScale > 1.25f || LocalConfiguration.current.screenWidthDp < 340
    val archiveAvailable = ObservationPolicy.archiveStart(event.receivedAtMs, zone) != null
    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        shape = MaterialTheme.shapes.large,
        color = scheme.surface,
    ) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(onClickLabel = stringResource(R.string.feed21_details), role = Role.Button, onClick = select)
                .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SignalIcon(event)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (largeType) {
                    Text(time, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
                }
                Text(
                    stringResource(row.title()),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (event.reviewed) scheme.onSurfaceVariant else scheme.onSurface,
                )
                Text(
                    row.camera.name.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val channel = event.channel?.takeIf { row.camera.dualLens }?.let {
                    stringResource(R.string.feed21_channel, it)
                }
                val report = row.episode?.takeIf { it.reports > 1 }?.let {
                    stringResource(R.string.feed21_signals, it.reports)
                }
                val end = if (!event.active) stringResource(R.string.events_end) else null
                val lens = event.phone?.let { stringResource(R.string.vision28_lens, it.lens + 1) }
                val meta = listOfNotNull(channel, lens, report, end)
                if (meta.isNotEmpty()) {
                    Text(meta.joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (!largeType) Text(time, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
                if (archiveAvailable) {
                    TextButton(onClick = open, modifier = Modifier.heightIn(min = 48.dp)) {
                        val label = stringResource(R.string.feed23_archive, row.camera.name.orEmpty(), time)
                        Glyph(R.drawable.ic_archive, label, size = 19)
                        if (!largeType) {
                            Text(
                                stringResource(R.string.player_archive),
                                Modifier.padding(start = 5.dp),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EventTime(
    row: FeedEntry,
    zone: ZoneId,
) {
    val clock = remember(zone) { DateTimeFormatter.ofPattern("HH:mm:ss").withZone(zone) }

    fun at(ms: Long) = clock.format(Instant.ofEpochMilli(ms))
    val event = row.event
    val channel = event.channel?.let { stringResource(R.string.channel_number, it) }
    val end = row.episode?.endMs
    val kind =
        when {
            event.phone != null -> stringResource(R.string.vision28_lens, checkNotNull(event.phone).lens + 1)
            end != null -> {
                val endDay = Instant.ofEpochMilli(end).atZone(zone).toLocalDate()
                if (endDay == row.localDay(zone)) at(end) else endDay.toString() + " " + at(end)
            }
            row.episode != null -> stringResource(R.string.ai_no_end)
            event.active -> stringResource(R.string.events_begin)
            else -> stringResource(R.string.events_end)
        }
    Text(
        listOfNotNull(at(event.receivedAtMs), kind, channel).joinToString(" · "),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun EventArchive(
    row: FeedEntry,
    saved: List<SavedCamera>,
    dismiss: () -> Unit,
    open: (FeedEntry) -> Unit,
) {
    val zone = ZoneId.systemDefault()
    val start = ObservationPolicy.archiveStart(row.event.receivedAtMs, zone)
    val clock = DateTimeFormatter.ofPattern("dd.MM HH:mm:ss")
    val alternatives = row.otherViews(saved)
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var saving by remember(row) { mutableStateOf(false) }
    var failed by remember(row) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!saving) dismiss() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SignalIcon(row.event)
                Text(stringResource(row.title()), style = MaterialTheme.typography.headlineSmall)
            }
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(row.camera.name.orEmpty(), style = MaterialTheme.typography.titleMedium)
                EventTime(row, zone)
                row.episode?.takeIf { it.reports > 1 }?.let {
                    Text(stringResource(R.string.ai_signals, it.reports), style = MaterialTheme.typography.bodySmall)
                }
                if (start != null) {
                    Text(stringResource(R.string.events20_approx, start.format(clock)))
                }
                Detail(if (row.event.phone == null) R.string.feed_video_note else R.string.vision28_archive)
                if (failed) Text(stringResource(R.string.feed21_save_failed), color = MaterialTheme.colorScheme.error)
                TextButton(enabled = !saving, onClick = {
                    saving = true
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            CameraEventStore.markReviewed(context, row.camera.id, row.event, !row.event.reviewed)
                        }
                        saving = false
                        failed = !ok
                        if (ok) dismiss()
                    }
                }) {
                    val action = when {
                        saving -> R.string.feed21_save
                        row.event.reviewed -> R.string.events20_unread
                        else -> R.string.events20_review
                    }
                    Text(stringResource(action))
                }
                if (alternatives.isNotEmpty()) {
                    Detail(R.string.events20_angles)
                    alternatives.forEach { other ->
                        TextButton(enabled = !saving && start != null, onClick = { open(other) }) {
                            Text(other.camera.name.orEmpty())
                        }
                    }
                }
            }
        },
        confirmButton = {
            FilledTonalButton(enabled = !saving && start != null, onClick = { open(row) }) {
                Text(stringResource(R.string.feed21_open))
            }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
