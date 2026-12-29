package myicsee.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import myicsee.app.camera.CameraWallTile
import myicsee.app.camera.HomeVisibility
import myicsee.app.camera.SavedCamera
import myicsee.app.camera.homeSources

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
        snapshotFlow {
            val layout = list.layoutInfo
            val rows = layout.visibleItemsInfo.mapNotNull { item ->
                val key = item.key as? String ?: return@mapNotNull null
                if (!key.startsWith("saved-")) return@mapNotNull null
                val top = maxOf(item.offset, layout.viewportStartOffset)
                val bottom = minOf(item.offset + item.size, layout.viewportEndOffset)
                HomeVisibility(key.removePrefix("saved-"), bottom - top, item.size)
            }
            homeSources(records, rows, lenses, editing)
        }.collect { selected ->
            if (host.acceptsPreview(epoch) && host.liveHome) board.show(selected)
        }
    }
}

internal class HomePicture(
    val tile: CameraWallTile?,
    val height: Dp,
    val retry: (CameraWallTile) -> Unit,
    val editRoute: () -> Unit,
    val pause: () -> Unit,
)

@Composable
internal fun HomeLiveCard(
    card: CardState,
    act: CardActions,
    live: HomePicture,
    options: @Composable () -> Unit,
) {
    val tile = live.tile
    val frame = tile?.frame
    val error = tile?.error ?: 0
    val playing = frame != null && !tile.buffering
    val name = card.record.name.orEmpty()
    val open = stringResource(R.string.home_open_camera, name)
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    name,
                    modifier = Modifier.weight(1f)
                        .clickable(enabled = card.ready, onClickLabel = open, onClick = act.open),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                when {
                    error != 0 -> Text(
                        stringResource(R.string.home_live_failed),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    tile?.recovering == true -> Text(
                        stringResource(R.string.stream_tile_reconnecting),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    playing -> Text(
                        stringResource(
                            if (tile?.lightweight == true) R.string.stream_light_live else R.string.home_live_on,
                        ),
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                options()
            }
            Box(
                Modifier.fillMaxWidth().height(live.height).background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                if (frame != null) key(frame) {
                    AndroidView(factory = { frame }, modifier = Modifier.fillMaxSize())
                }
                Box(
                    Modifier.fillMaxSize().clickable(
                        enabled = card.ready,
                        role = Role.Button,
                        onClickLabel = open,
                        onClick = act.open,
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        error != 0 && tile != null -> Column(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                stringResource(error),
                                color = Color.White,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 3,
                                textAlign = TextAlign.Center,
                                overflow = TextOverflow.Ellipsis,
                            )
                            FilledTonalButton(enabled = card.ready, onClick = { live.retry(tile) }) {
                                Text(stringResource(R.string.camera_preview_retry))
                            }
                        }
                        playing -> Unit
                        tile != null -> CircularProgressIndicator(Modifier.size(32.dp), color = Color.White)
                        else -> Glyph(R.drawable.ic_expand, open, color = Color.White)
                    }
                }
            }
        }
    }
}
