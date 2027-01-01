package myicsee.app

import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import myicsee.app.camera.CameraWallTile
import myicsee.app.camera.HomeCandidates
import myicsee.app.camera.LiveFailure
import myicsee.app.camera.SavedCamera
import myicsee.app.camera.streamLabel

/** Account for actual visibility, not which items the lazy list happens to pre-compose. */
@Composable
internal fun RunHomeVideo(
    host: MainActivity,
    list: LazyListState,
    records: List<SavedCamera>,
    lenses: Map<String, Int>,
    epoch: Int,
    editing: String?,
) {
    val board = host.board
    DisposableEffect(board, epoch) { onDispose { board.stop() } }
    LaunchedEffect(board, epoch, list, records, editing) {
        val candidates = HomeCandidates(records)
        snapshotFlow {
            val layout = list.layoutInfo
            candidates.select(layout.visibleItemsInfo, lenses, editing, { it.key }) { item ->
                val top = maxOf(item.offset, layout.viewportStartOffset)
                val bottom = minOf(item.offset + item.size, layout.viewportEndOffset)
                if (item.size > 0) (bottom - top).toDouble() / item.size else 0.0
            }
        }.collect { selected ->
            if (host.acceptsPreview(epoch)) board.show(selected)
        }
    }
}

internal class HomePicture(
    val tile: CameraWallTile?,
    val height: Dp,
    val retry: (CameraWallTile) -> Unit,
    val editRoute: () -> Unit,
)

@Composable
internal fun ArchiveButton(card: CardState, act: CardActions) {
    IconButton(onClick = act.archive, enabled = card.ready) {
        Glyph(R.drawable.ic_archive, stringResource(R.string.home21_archive, card.record.name.orEmpty()),
            size = 22, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeLiveCard(
    card: CardState,
    act: CardActions,
    live: HomePicture,
    openOptions: () -> Unit,
    options: @Composable () -> Unit,
) {
    val tile = live.tile
    val frame = tile?.frame
    val error = tile?.error ?: 0
    val playing = frame != null && !tile.buffering && !tile.recovering && error == 0
    val name = card.record.name.orEmpty()
    val open = stringResource(R.string.home_open_camera, name)
    val quick = stringResource(R.string.home29_quick_settings, name)
    // A long press only reveals the same menu as More. Never start a second player or issue a command.
    fun Modifier.openOrConfigure() = combinedClickable(
        enabled = card.ready,
        role = Role.Button,
        onClickLabel = open,
        onClick = act.open,
        onLongClickLabel = quick,
        onLongClick = openOptions,
    )
    val scheme = MaterialTheme.colorScheme
    val color = when {
        error != 0 -> scheme.error
        playing -> scheme.primary
        else -> scheme.onSurfaceVariant
    }
    val status = when {
        tile?.watching == true -> R.string.stream28_waiting
        error != 0 -> R.string.home_live_failed
        tile?.switching == true -> R.string.route22_switch
        tile?.recovering == true -> R.string.home21_recover
        playing -> if (tile?.lightweight == true) R.string.home21_lite else R.string.home21_ok
        tile == null -> R.string.home21_off
        else -> R.string.home21_connect
    }
    Surface(shape = MaterialTheme.shapes.large, color = scheme.surface) {
        Column {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(start = 14.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).openOrConfigure().heightIn(min = 48.dp).padding(vertical = 5.dp),
                    verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (card.pinned) Glyph(R.drawable.ic_pin21, stringResource(R.string.home21_pinned), 16, scheme.primary)
                        Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(6.dp).background(color, CircleShape))
                        Text(if (playing) tile.streamLabel(status) else stringResource(status),
                            color = color, style = MaterialTheme.typography.labelMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (card.record.dualLens) {
                    val other = 1 - card.lens
                    val label = stringResource(R.string.home21_lens, card.lens + 1, other + 1)
                    TextButton(onClick = { act.switch(other) }, enabled = card.ready,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                        modifier = Modifier.heightIn(min = 48.dp)) {
                        Row(Modifier.background(scheme.primaryContainer, CircleShape)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Glyph(R.drawable.ic_overlay_swap, label, 17, scheme.onPrimaryContainer)
                            Text(stringResource(R.string.home21_lens_label, card.lens + 1),
                                style = MaterialTheme.typography.labelMedium, color = scheme.onPrimaryContainer)
                        }
                    }
                }
                ArchiveButton(card, act)
                options()
            }
            Box(
                Modifier.fillMaxWidth().height(live.height).background(Color(0xFF080F17)),
                contentAlignment = Alignment.Center,
            ) {
                if (frame != null) key(frame) {
                    AndroidView(factory = { frame }, modifier = Modifier.fillMaxSize())
                }
                if (error != 0 && tile != null) {
                    OfflinePanel(card, act, error, live.editRoute) { live.retry(tile) }
                } else {
                    Box(
                        Modifier.fillMaxSize().openOrConfigure(),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            playing -> {
                                Box(Modifier.align(Alignment.BottomEnd).padding(10.dp)
                                    .background(Color(0xAD09111C), CircleShape).padding(8.dp)) {
                                    Glyph(R.drawable.ic_expand, open, size = 18, color = Color.White)
                                }
                            }
                            tile != null -> CircularProgressIndicator(Modifier.size(30.dp), color = Color(0xFF7BE9D4),
                                strokeWidth = 3.dp)
                            else -> Glyph(R.drawable.ic_play, open, 32, Color.White)
                        }
                    }
                }
            }
            CameraShortcuts(card, playing, act.shortcut, live.editRoute)
        }
    }
}

internal fun recoveryHint(error: Int): Int = when {
    error == R.string.unreadable -> R.string.home21_locked
    error == R.string.home_vpn_lost || error == R.string.route_lost -> R.string.home21_route
    error == R.string.camera_preview_network -> R.string.home21_wifi
    LiveFailure.accessIssue(error) || error == R.string.camera_preview_credentials -> R.string.home21_auth
    myicsee.app.camera.RecoveryBudget.formatIssue(error) -> R.string.home21_format
    else -> R.string.home21_lost
}

@Composable
private fun OfflinePanel(
    card: CardState,
    act: CardActions,
    error: Int,
    editRoute: () -> Unit,
    retry: () -> Unit,
) {
    val hint = recoveryHint(error)
    val route = hint == R.string.home21_route
    var help by remember(card.record.id, error) { mutableStateOf(false) }
    val action = when {
        route -> R.string.home21_network
        hint == R.string.home21_auth || hint == R.string.home21_format -> R.string.home21_repair
        else -> R.string.camera_preview_retry
    }
    val go = when (action) {
        R.string.home21_network -> editRoute
        R.string.home21_repair -> act.open
        else -> retry
    }
    if (help) {
        AlertDialog(
            onDismissRequest = { help = false },
            title = { Text(card.record.name.orEmpty()) },
            text = { Text(stringResource(error)) },
            confirmButton = { TextButton(onClick = { help = false; go() }, enabled = card.ready) {
                Text(stringResource(action))
            } },
            dismissButton = { TextButton({ help = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF172F40),Color(0xFF101A29)))),
        contentAlignment = Alignment.Center,
    ) {
        val scale = LocalDensity.current.fontScale
        val showIcon = maxHeight.value > 120 * scale
        val compact = maxHeight.value < 110 * scale
        Column(Modifier.padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 8.dp)) {
            if (showIcon) Glyph(R.drawable.ic_camera, color = Color(0xFFB5C9D9), size = 28)
            if (!compact || this@BoxWithConstraints.maxHeight.value >= 85 * scale) {
                Text(stringResource(hint), color = Color.White,
                    style = MaterialTheme.typography.bodyMedium, maxLines = if (compact) 1 else 2,
                    textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(enabled = card.ready, onClick = go,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp)) {
                    Text(stringResource(action), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = { help = true }) {
                    Text(stringResource(R.string.home21_why), color = Color(0xFF96EAD9),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
