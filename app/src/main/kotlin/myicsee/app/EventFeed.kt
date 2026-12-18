package myicsee.app

import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import myicsee.app.camera.CameraEventStore
import myicsee.app.camera.CameraObservationService
import myicsee.app.camera.CameraPreviewActivity
import myicsee.app.camera.SavedCamera
import myicsee.core.AlarmEvent
import myicsee.core.AlarmKind
import myicsee.core.PersonEpisode
import myicsee.core.PersonEpisodes
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private const val ARROW_SIZE = 18

internal data class FeedEntry(
    val camera: SavedCamera,
    val event: AlarmEvent,
    val episode: PersonEpisode? = null,
) {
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
    LaunchedEffect(saved, revision) {
        feed =
            withContext(Dispatchers.IO) {
                var partial = false
                val entries = mutableListOf<FeedEntry>()
                for (record in saved) {
                    ensureActive()
                    val history = if (record.name != null) CameraEventStore.load(app, record.id) else null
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
    Timeline(current, cameras) { item, day ->
        context.startActivity(
            Intent(context, CameraPreviewActivity::class.java)
                .putExtra(CameraPreviewActivity.EXTRA_ID, item.camera.id)
                .putExtra(CameraPreviewActivity.EXTRA_ARCHIVE_DAY, day.toEpochDay())
                .putExtra(CameraPreviewActivity.EXTRA_ARCHIVE_CHANNEL, item.event.channel ?: -1),
        )
    }
}

@Composable
internal fun Timeline(
    feed: EventFeed,
    cameras: () -> Unit,
    archive: (FeedEntry, LocalDate) -> Unit,
) {
    val zone = ZoneId.systemDefault()
    val dates = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    var kind by remember { mutableStateOf<AlarmKind?>(null) }
    var selection by remember(feed) { mutableStateOf<FeedEntry?>(null) }
    val grouped =
        remember(feed, kind, zone) {
            val visible = if (kind == AlarmKind.HUMAN) feed.episodes() else feed
            visible.grouped(kind, zone)
        }
    Column(Modifier.fillMaxSize()) {
        TimelineFilters(feed, kind) { kind = it }
        key(kind) {
            LazyColumn(
                Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (feed.entries.isEmpty()) {
                    item {
                        Panel {
                            SectionHeading(R.drawable.ic_events, R.string.feed_none)
                            Detail(R.string.feed_hint)
                            FilledTonalButton(onClick = cameras) { Text(stringResource(R.string.feed_view)) }
                        }
                    }
                } else if (grouped.isEmpty()) {
                    item { Detail(R.string.feed_empty_filter) }
                }
                grouped.forEach { (day, rows) ->
                    item {
                        Text(
                            stringResource(R.string.ai_summary_day, dates.format(day), rows.size),
                            Modifier.padding(top = 8.dp),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    items(rows) { row -> EventCard(row, zone) { selection = row } }
                }
            }
        }
    }
    selection?.let { row ->
        val day = row.localDay(zone)
        EventArchive(row, dates.format(day), { selection = null }) {
            selection = null
            archive(row, day)
        }
    }
}

@Composable
private fun TimelineFilters(
    feed: EventFeed,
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
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Detail(if (kind == AlarmKind.HUMAN) R.string.ai_event_summary else R.string.ai_notice)
        if (feed.partial) Text(stringResource(R.string.feed_failed), color = MaterialTheme.colorScheme.error)
        if (feed.entries.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                labels.forEach { (value, label) ->
                    FilterChip(
                        selected = kind == value,
                        onClick = { select(value) },
                        label = { Text(stringResource(label)) },
                        shape = CircleShape,
                        leadingIcon =
                            if (kind == value) {
                                { Glyph(R.drawable.ic_done, size = ARROW_SIZE) }
                            } else {
                                null
                            },
                    )
                }
            }
        }
    }
}

@Composable
private fun EventCard(
    row: FeedEntry,
    zone: ZoneId,
    select: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val event = row.event
    val (icon, label) =
        when (event.kind) {
            AlarmKind.HUMAN -> R.drawable.ic_person to R.string.events_human
            AlarmKind.MOTION -> R.drawable.ic_motion to R.string.events_motion
            AlarmKind.OTHER -> R.drawable.ic_events to R.string.events_other
        }
    Surface(onClick = select, shape = MaterialTheme.shapes.large) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(shape = CircleShape, color = if (event.active) scheme.primaryContainer else scheme.surfaceVariant) {
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Glyph(icon) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(row.camera.name.orEmpty(), style = MaterialTheme.typography.titleMedium)
                val episode = row.episode
                if (episode == null) Detail(label) else Detail(R.string.ai_episodes)
                EventTime(row, zone)
                if (episode != null && episode.reports > 1) {
                    Text(
                        stringResource(R.string.ai_signals, episode.reports),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            Glyph(R.drawable.ic_right, stringResource(R.string.events_archive), ARROW_SIZE, scheme.onSurfaceVariant)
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
    day: String,
    dismiss: () -> Unit,
    open: () -> Unit,
) {
    val blocked = CameraObservationService.activeCameraId != null
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.feed_archive, day)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(row.camera.name.orEmpty())
                Detail(if (blocked) R.string.feed_conflict else R.string.events_archive_note)
            }
        },
        confirmButton = { TextButton(enabled = !blocked, onClick = open) { Text(stringResource(R.string.feed_open)) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
