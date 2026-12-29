package myicsee.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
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
private const val MARKER_SIZE = 36
private const val MARKER_OFFSET = 14
private const val HALF = 0.5f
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
    var feed by remember(saved, revision) { mutableStateOf<EventFeed?>(null) }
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
    }
    val current = feed
    if (current == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    Column(Modifier.fillMaxSize()) {
        RunningObservers(saved)
        Timeline(current, cameras, saved) { item ->
            EventArchiveLink.intent(context, item.camera.id, item.event)?.let { context.startActivity(it) }
        }
    }
}

@Composable
private fun RunningObservers(saved: List<SavedCamera>) {
    val context = LocalContext.current
    val running by CameraObservationService.running.collectAsStateWithLifecycle()
    for (camera in saved) {
        val owner = running[camera.id] ?: continue
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.events20_active, owner.slot, camera.name.orEmpty()),
                Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge,
            )
            TextButton(onClick = { CameraObservationService.stopSession(context, owner) }) {
                Text(stringResource(R.string.events_stop))
            }
        }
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
    val sources = remember(feed) { feed.entries.map { it.camera }.distinctBy { it.id } }
    var kind by remember { mutableStateOf<AlarmKind?>(null) }
    var camera by remember(sources) { mutableStateOf<SavedCamera?>(null) }
    var selection by remember(saved) { mutableStateOf<FeedEntry?>(null) }
    val grouped = remember(feed, kind, zone, camera) { feed.filtered(camera?.id, kind, zone) }
    Column(Modifier.fillMaxSize()) {
        if (sources.isNotEmpty()) TimelineFilters(kind) { kind = it }
        key(kind, camera?.id) {
            LazyColumn(
                Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            ) {
                if (sources.isNotEmpty()) {
                    item { SourceFilter(sources, camera, kind) { camera = it } }
                }
                if (feed.partial) {
                    item { Text(stringResource(R.string.feed_failed), color = MaterialTheme.colorScheme.error) }
                }
                if (feed.entries.isEmpty()) {
                    item { EmptyTimeline(cameras) }
                } else if (grouped.isEmpty()) {
                    item {
                        Panel {
                            Detail(R.string.feed_empty_filter)
                            TextButton(onClick = {
                                kind = null
                                camera = null
                            }) {
                                Text(stringResource(R.string.feed_source_reset))
                            }
                        }
                    }
                }
                grouped.forEach { (day, rows) ->
                    item { EventDate(day, dates, rows.size) }
                    itemsIndexed(rows) { index, row ->
                        val marker = Marker(index == 0, index == rows.lastIndex)
                        EventCard(row, zone, marker) { selection = row }
                    }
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
private fun EmptyTimeline(cameras: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(shape = CircleShape, color = scheme.primaryContainer) {
            Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
                Glyph(R.drawable.ic_events, size = MARKER_SIZE, color = scheme.onPrimaryContainer)
            }
        }
        Text(
            stringResource(R.string.feed_none),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.feed_hint),
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
        )
        FilledTonalButton(onClick = cameras, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.feed_view))
        }
    }
}

@Composable
private fun TimelineFilters(
    kind: AlarmKind?,
    select: (AlarmKind?) -> Unit,
) {
    val labels =
        listOf(
            null to R.string.feed_all,
            AlarmKind.HUMAN to R.string.feed_people,
            AlarmKind.MOTION to R.string.feed_motion,
            AlarmKind.OTHER to R.string.feed_other,
        )
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .selectableGroup()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        labels.forEach { (value, label) ->
            val selected = kind == value
            Box(
                Modifier
                    .widthIn(min = 48.dp)
                    .heightIn(min = 48.dp)
                    .selectable(selected, role = Role.RadioButton) { select(value) },
                contentAlignment = Alignment.Center,
            ) {
                val fill = if (selected) colors.primary else colors.surface
                Text(
                    stringResource(label),
                    Modifier.background(fill, CircleShape).padding(horizontal = 10.dp, vertical = 8.dp),
                    color = if (selected) colors.onPrimary else colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun SourceFilter(
    sources: List<SavedCamera>,
    camera: SavedCamera?,
    kind: AlarmKind?,
    select: (SavedCamera?) -> Unit,
) {
    val summary = if (kind == AlarmKind.HUMAN) R.string.ai_event_summary else R.string.ai_notice
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (sources.size > 1) {
            Box(Modifier.weight(1f)) {
                SourceMenu(sources, camera, select)
            }
        }
        Text(
            stringResource(summary),
            Modifier.weight(1f).padding(vertical = 6.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = if (sources.size > 1) TextAlign.End else TextAlign.Start,
        )
    }
}

@Composable
private fun SourceMenu(
    sources: List<SavedCamera>,
    camera: SavedCamera?,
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
                        Text(source?.name ?: all)
                        if (source?.host != null && source.host != source.name) {
                            Text(source.host, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                },
                trailingIcon =
                    if (source == camera) {
                        { Glyph(R.drawable.ic_done, color = MaterialTheme.colorScheme.primary) }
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

private data class Marker(
    val first: Boolean,
    val last: Boolean,
) {
    @Composable
    fun Indicator(
        kind: AlarmKind,
        active: Boolean,
    ) {
        val scheme = MaterialTheme.colorScheme
        val badge =
            when {
                !active -> scheme.surfaceVariant
                kind == AlarmKind.HUMAN -> scheme.primaryContainer
                else -> scheme.secondaryContainer
            }
        val icon =
            when (kind) {
                AlarmKind.HUMAN -> R.drawable.ic_person
                AlarmKind.MOTION -> R.drawable.ic_motion
                AlarmKind.OTHER -> R.drawable.ic_events
            }
        Surface(
            modifier = Modifier.padding(top = MARKER_OFFSET.dp),
            shape = CircleShape,
            color = badge,
        ) {
            Box(Modifier.size(MARKER_SIZE.dp), contentAlignment = Alignment.Center) { Glyph(icon, size = 20) }
        }
    }
}

@Composable
private fun EventCard(
    row: FeedEntry,
    zone: ZoneId,
    marker: Marker,
    select: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val event = row.event
    val label =
        when (event.kind) {
            AlarmKind.HUMAN -> if (row.episode == null) R.string.feed_person else R.string.ai_episodes
            AlarmKind.MOTION -> R.string.feed_motion
            AlarmKind.OTHER -> R.string.feed_other_alarm
        }
    Row(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                val inset = MARKER_SIZE.dp.toPx() * HALF
                val x = if (layoutDirection == LayoutDirection.Ltr) inset else size.width - inset
                val center = MARKER_OFFSET.dp.toPx() + inset
                val start = if (marker.first) center else 0f
                val end = if (marker.last) center else size.height
                drawLine(scheme.outlineVariant, Offset(x, start), Offset(x, end), 2.dp.toPx())
            }.clickable(onClickLabel = stringResource(R.string.events_archive), role = Role.Button, onClick = select),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        marker.Indicator(event.kind, event.active)
        Surface(Modifier.weight(1f).padding(vertical = 4.dp), shape = MaterialTheme.shapes.medium) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
                    Text(row.camera.name.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                    EventTime(row, zone)
                    if (event.reviewed) {
                        Text(
                            stringResource(R.string.events20_read),
                            color = scheme.primary,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    row.episode?.takeIf { it.reports > 1 }?.let {
                        Text(
                            stringResource(R.string.ai_signals, it.reports),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                Glyph(R.drawable.ic_right, size = ARROW_SIZE, color = scheme.onSurfaceVariant)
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
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.events_archive)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(row.camera.name.orEmpty(), style = MaterialTheme.typography.titleMedium)
                EventTime(row, zone)
                if (start != null) {
                    Text(stringResource(R.string.events20_approx, start.format(clock)))
                }
                Detail(R.string.feed_video_note)
                if (failed) Detail(R.string.feed_failed)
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
                    Text(stringResource(if (row.event.reviewed) R.string.events20_unread else R.string.events20_review))
                }
                if (alternatives.isNotEmpty()) {
                    Detail(R.string.events20_angles)
                    alternatives.forEach { other ->
                        TextButton(enabled = start != null, onClick = { open(other) }) {
                            Text(other.camera.name.orEmpty())
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = start != null, onClick = { open(row) }) {
                Text(stringResource(R.string.feed_open))
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
