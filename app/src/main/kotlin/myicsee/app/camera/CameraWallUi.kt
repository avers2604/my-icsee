package myicsee.app.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import myicsee.app.Glyph
import myicsee.app.R

@Composable
internal fun CameraWallScreen(
    tiles: List<CameraWallTile>?,
    choices: List<WallSource>,
    resumed: Boolean,
    back: () -> Unit,
    expand: (WallSource) -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.safeDrawingPadding().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = back) { Glyph(R.drawable.ic_back, stringResource(R.string.nav_back)) }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.wall_title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.wall_muted),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (!tiles.isNullOrEmpty()) {
                    val playing = tiles.any { it.active }
                    FilledTonalButton(
                        enabled = resumed,
                        onClick = {
                            if (playing) tiles.forEach { it.stop() } else tiles.forEach { it.start() }
                        },
                    ) {
                        Text(stringResource(if (playing) R.string.wall_stop_all else R.string.wall_play_all))
                    }
                }
            }
            when {
                tiles == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                tiles.isEmpty() -> Text(stringResource(R.string.wall_unavailable))
                else -> WallGrid(tiles, choices, resumed, expand)
            }
        }
    }
}

/** Resize the same two views when the screen rotates. No second decoder allocation on rotation. */
@Composable
private fun WallGrid(
    tiles: List<CameraWallTile>,
    choices: List<WallSource>,
    resumed: Boolean,
    expand: (WallSource) -> Unit,
) {
    Layout(
        modifier = Modifier.fillMaxSize(),
        content = {
            tiles.forEachIndexed { index, tile ->
                val other = tiles[1 - index].source
                Tile(tile, choices.filter { it.distinctFrom(other) }, resumed, tiles[1 - index].active, expand)
            }
        },
    ) { children, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val sideBySide = width > height
        val gap = 10.dp.roundToPx()
        val w = if (sideBySide) (width - gap).coerceAtLeast(0) / 2 else width
        val h = if (sideBySide) height else (height - gap).coerceAtLeast(0) / 2
        val cells = children.map { it.measure(Constraints.fixed(w, h)) }
        layout(width, height) {
            cells[0].placeRelative(0, 0)
            if (sideBySide) cells[1].placeRelative(w + gap, 0) else cells[1].placeRelative(0, h + gap)
        }
    }
}

@Composable
private fun Tile(
    tile: CameraWallTile,
    options: List<WallSource>,
    resumed: Boolean,
    otherActive: Boolean,
    expand: (WallSource) -> Unit,
) {
    Surface(shape = MaterialTheme.shapes.medium) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SourcePicker(tile, options, resumed) }
                if (tile.active) {
                    IconButton(onClick = tile::stop) {
                        Glyph(R.drawable.ic_close, stringResource(R.string.wall_stop))
                    }
                }
                IconButton(onClick = { expand(tile.source) }, enabled = resumed) {
                    Glyph(R.drawable.ic_expand, stringResource(R.string.card_open_live))
                }
            }
            Box(
                Modifier.fillMaxSize().background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                val frame = tile.frame
                if (frame != null) {
                    key(frame) { AndroidView(factory = { frame }, modifier = Modifier.fillMaxSize()) }
                    if (tile.buffering) CircularProgressIndicator()
                } else {
                    val failed = tile.error != 0
                    Column(
                        Modifier.verticalScroll(rememberScrollState()).padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (failed) {
                            Text(
                                stringResource(tile.error),
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        FilledTonalButton(onClick = tile::start, enabled = resumed) {
                            Glyph(R.drawable.ic_play, size = 18)
                            Text(
                                stringResource(when {
                                    failed -> R.string.camera_preview_retry
                                    otherActive -> R.string.route22_connect_other
                                    else -> R.string.open_stream
                                }),
                                Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourcePicker(
    tile: CameraWallTile,
    options: List<WallSource>,
    resumed: Boolean,
) {
    var menu by remember(resumed, tile.source) { mutableStateOf(false) }
    val canChoose = options.size > 1
    val source = tile.source
    val changeLabel = stringResource(R.string.wall_change)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(resumed && canChoose, changeLabel, Role.Button) { menu = true }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                tile.source.label(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                when {
                    tile.switching -> stringResource(R.string.route22_switch)
                    tile.active && !tile.buffering -> tile.streamLabel(R.string.wall_live)
                    tile.active -> stringResource(R.string.home21_connect)
                    else -> source.camera.host.orEmpty()
                },
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        if (canChoose) Glyph(R.drawable.ic_edit, size = 18)
    }
    DropdownMenu(menu, onDismissRequest = { menu = false }) {
        options.forEach { choice ->
            DropdownMenuItem(
                text = {
                    Column {
                        Text(choice.label(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(choice.camera.host.orEmpty(), style = MaterialTheme.typography.bodySmall)
                    }
                },
                trailingIcon = { if (choice == tile.source) Glyph(R.drawable.ic_done) },
                onClick = {
                    menu = false
                    tile.select(choice)
                },
            )
        }
    }
}

@Composable
private fun WallSource.label(): String {
    val name = camera.name.orEmpty()
    return if (camera.dualLens) name + " · " + stringResource(R.string.card_lens, lens + 1) else name
}
