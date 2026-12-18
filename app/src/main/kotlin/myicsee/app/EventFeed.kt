package myicsee.app

import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal data class FeedEntry(val camera: SavedCamera, val event: AlarmEvent) {
    fun localDay(zone: ZoneId): LocalDate = Instant.ofEpochMilli(event.receivedAtMs).atZone(zone).toLocalDate()
}

internal data class EventFeed(val entries: List<FeedEntry>, val partial: Boolean) {
    fun grouped(kind: AlarmKind?, zone: ZoneId) = entries.asSequence()
        .filter { kind == null || it.event.kind == kind }
        .sortedByDescending { it.event.receivedAtMs }
        .groupBy { it.localDay(zone) }
}

@Composable
internal fun EventScreen(saved: List<SavedCamera>, revision: Int, cameras: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext
    var feed by remember(saved, revision) { mutableStateOf<EventFeed?>(null) }
    LaunchedEffect(saved, revision) {
        feed = withContext(Dispatchers.IO) {
            var partial = false
            val entries = mutableListOf<FeedEntry>()
            for (record in saved) {
                ensureActive()
                val history = if (record.name != null) CameraEventStore.load(app, record.id) else null
                if (history == null) partial = true
                else history.forEach { entries += FeedEntry(record, it) }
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
        context.startActivity(Intent(context, CameraPreviewActivity::class.java)
            .putExtra(CameraPreviewActivity.EXTRA_ID, item.camera.id)
            .putExtra(CameraPreviewActivity.EXTRA_ARCHIVE_DAY, day.toEpochDay())
            .putExtra(CameraPreviewActivity.EXTRA_ARCHIVE_CHANNEL, item.event.channel ?: -1))
    }
}

@Composable
internal fun Timeline(feed: EventFeed, cameras: () -> Unit, archive: (FeedEntry, LocalDate) -> Unit) {
    val zone = ZoneId.systemDefault()
    val dates = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    val times = remember { DateTimeFormatter.ofPattern("HH:mm:ss") }
    var kind by remember { mutableStateOf<AlarmKind?>(null) }
    var selection by remember(feed) { mutableStateOf<FeedEntry?>(null) }
    val grouped = remember(feed, kind, zone) { feed.grouped(kind, zone) }
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Detail(R.string.feed_info)
            if (feed.partial) Text(stringResource(R.string.feed_failed), color = scheme.error)
            if (feed.entries.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(null to R.string.feed_all, AlarmKind.HUMAN to R.string.feed_people,
                        AlarmKind.MOTION to R.string.feed_motion, AlarmKind.OTHER to R.string.feed_other).forEach { (value, label) ->
                        FilterChip(selected = kind == value, onClick = { kind = value }, label = { Text(stringResource(label)) })
                    }
                }
            }
        }
        key(kind) {
            LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (feed.entries.isEmpty()) item {
                    Panel {
                        SectionHeading(R.drawable.ic_events, R.string.feed_none)
                        Detail(R.string.feed_hint)
                        FilledTonalButton(onClick = cameras) { Text(stringResource(R.string.feed_view)) }
                    }
                } else if (grouped.isEmpty()) item { Detail(R.string.feed_empty_filter) }
                grouped.forEach { (day, rows) ->
                    item { Text(dates.format(day), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium) }
                    items(rows) { row ->
                        val event = row.event
                        val (icon, label) = when (event.kind) {
                            AlarmKind.HUMAN -> R.drawable.ic_person to R.string.events_human
                            AlarmKind.MOTION -> R.drawable.ic_motion to R.string.events_motion
                            AlarmKind.OTHER -> R.drawable.ic_events to R.string.events_other
                        }
                        Surface(onClick = { selection = row }, shape = MaterialTheme.shapes.medium) {
                            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Surface(shape = CircleShape, color = if (event.active) scheme.primaryContainer else scheme.surfaceVariant) {
                                    Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) { Glyph(icon) }
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(row.camera.name.orEmpty(), style = MaterialTheme.typography.titleMedium)
                                    Detail(label)
                                    val time = times.format(Instant.ofEpochMilli(event.receivedAtMs).atZone(zone))
                                    val state = stringResource(if (event.active) R.string.events_begin else R.string.events_end)
                                    val channel = event.channel?.let { stringResource(R.string.channel_number, it) }
                                    Text(listOfNotNull(time, state, channel).joinToString(" · "), style = MaterialTheme.typography.labelMedium,
                                        color = scheme.onSurfaceVariant)
                                }
                                Glyph(R.drawable.ic_right, stringResource(R.string.events_archive), 18, scheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
    selection?.let { row ->
        val day = row.localDay(zone)
        val blocked = CameraObservationService.activeCameraId != null
        AlertDialog(onDismissRequest = { selection = null },
            title = { Text(stringResource(R.string.feed_archive, dates.format(day))) },
            text = { Text(row.camera.name.orEmpty() + "\n\n" + stringResource(if (blocked) R.string.feed_conflict else R.string.events_archive_note)) },
            confirmButton = {
                TextButton(enabled = !blocked, onClick = { selection = null; archive(row, day) }) { Text(stringResource(R.string.feed_open)) }
            },
            dismissButton = { TextButton(onClick = { selection = null }) { Text(stringResource(R.string.cancel)) } })
    }
}
