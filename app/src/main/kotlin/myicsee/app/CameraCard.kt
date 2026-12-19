package myicsee.app

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import myicsee.app.camera.SavedCamera
import myicsee.core.PreviewMode
import java.text.DateFormat
import java.util.Date

private const val CLOCK_ICON = 18
private const val CLOSE_ICON = 16
private const val PREVIEW_END = 0xFF192F4C
private const val PREVIEW_MIDDLE = 0xFF142538
private const val PREVIEW_MINT = 0xFF78EDD3
private const val PREVIEW_START = 0xFF104548
private const val STAMP_BACKGROUND = 0xCF08131C
private const val VIDEO_ASPECT_H = 9f
private const val VIDEO_ASPECT_W = 16f
private const val VIDEO_BACKGROUND = 0xFF080F17

internal data class PreviewStill(
    val bitmap: Bitmap,
    val receivedAt: Long,
)

internal data class CardState(
    val record: SavedCamera,
    val lens: Int,
    val still: PreviewStill?,
    val failed: Boolean,
    val request: PreviewMode?,
    val interval: Int?,
    val enabled: Boolean,
    val debug: Boolean,
) {
    val ready get() = enabled && record.name != null
}

internal data class CardActions(
    val switch: (Int) -> Unit,
    val preview: (PreviewMode) -> Unit,
    val toggleAuto: () -> Unit,
    val cancel: () -> Unit,
    val open: () -> Unit,
    val diagnose: () -> Unit,
    val rename: () -> Unit,
    val remove: () -> Unit,
    val tracking: () -> Unit,
)

@Composable
internal fun CameraCard(
    card: CardState,
    act: CardActions,
    player: @Composable () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.large, border = BorderStroke(1.dp, scheme.outlineVariant)) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            card.Header(act)
            if (card.record.name != null) {
                if (card.record.dualLens) LensPicker(card.lens, card.enabled, act.switch)
                card.Picture(act, player)
                if (card.failed) {
                    Text(
                        stringResource(R.string.home_preview_failed),
                        color = scheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (card.request != null) Loading(card.request, act.cancel) else Actions(card, act)
            }
        }
    }
}

@Composable
private fun CardState.Header(act: CardActions) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(shape = MaterialTheme.shapes.small, color = scheme.primaryContainer) {
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                Glyph(R.drawable.ic_camera, color = scheme.onPrimaryContainer)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                record.name ?: stringResource(R.string.unreadable),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            record.host?.let {
                val suffix = if (record.onvif) "ONVIF" else stringResource(R.string.stream_only)
                val kind = if (record.dualLens) "$suffix  ·  " + stringResource(R.string.dual_summary) else suffix
                Text(
                    if (it == record.name) kind else "$it  ·  $kind",
                    color = scheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Options(act)
    }
}

@Composable
private fun CardState.Options(act: CardActions) {
    val scheme = MaterialTheme.colorScheme
    var menu by remember(lens, enabled) { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }, enabled = enabled) {
            Glyph(R.drawable.ic_more, stringResource(R.string.camera_menu))
        }
        DropdownMenu(menu, onDismissRequest = { menu = false }) {
            @Composable fun action(
                label: Int,
                icon: Int,
                f: () -> Unit,
            ) {
                val color = if (label == R.string.remove) scheme.error else scheme.onSurface
                DropdownMenuItem(
                    text = { Text(stringResource(label), color = color) },
                    leadingIcon = { Glyph(icon, color = color) },
                    onClick = {
                        menu = false
                        f()
                    },
                )
            }
            if (record.name != null) {
                if (record.onvif) {
                    action(
                        R.string.card_jpeg,
                        R.drawable.ic_still,
                    ) { act.preview(PreviewMode.JPEG) }
                }
                action(
                    if (interval == null) R.string.preview_auto_start else R.string.preview_auto_stop,
                    R.drawable.ic_time,
                    act.toggleAuto,
                )
                action(R.string.rename_camera, R.drawable.ic_edit, act.rename)
                if (debug) action(R.string.hevc_diag_open, R.drawable.ic_settings, act.diagnose)
                HorizontalDivider()
            }
            action(R.string.remove, R.drawable.ic_trash, act.remove)
        }
    }
}

@Composable
private fun LensPicker(
    lens: Int,
    enabled: Boolean,
    switch: (Int) -> Unit,
) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        for (n in 0..1) {
            SegmentedButton(
                selected = lens == n,
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(n, 2),
                onClick = { if (lens != n) switch(n) },
            ) {
                Text(stringResource(R.string.card_lens, n + 1))
            }
        }
    }
}

@Composable
private fun CardState.Picture(
    act: CardActions,
    player: @Composable () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(VIDEO_ASPECT_W / VIDEO_ASPECT_H)
            .clip(MaterialTheme.shapes.medium)
            .background(Color(VIDEO_BACKGROUND)),
        contentAlignment = Alignment.Center,
    ) {
        when {
            request != null -> player()
            still != null -> {
                PictureFrame(still, ready, act.open)
            }
            else -> StreamPrompt(ready, act.open)
        }
        if (interval != null && request == null) {
            Surface(
                modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
                shape = CircleShape,
                onClick = act.toggleAuto,
                enabled = enabled,
                color = scheme.primaryContainer,
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp).heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        stringResource(R.string.card_auto, interval),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Glyph(R.drawable.ic_close, stringResource(R.string.preview_auto_stop), CLOSE_ICON)
                }
            }
        }
    }
}

@Composable
private fun BoxScope.PictureFrame(
    still: PreviewStill,
    ready: Boolean,
    open: () -> Unit,
) {
    val label = stringResource(R.string.camera_preview)
    Image(
        still.bitmap.asImageBitmap(),
        stringResource(R.string.home_preview_frame),
        contentScale = ContentScale.Fit,
        modifier =
            Modifier
                .fillMaxSize()
                .clickable(
                    enabled = ready,
                    role = Role.Button,
                    onClickLabel = label,
                    onClick = open,
                ),
    )
    Surface(
        modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp),
        shape = CircleShape,
        color = Color(STAMP_BACKGROUND),
        contentColor = Color.White,
    ) {
        Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
            Glyph(R.drawable.ic_play, size = 17)
        }
    }
    val config = LocalConfiguration.current
    val time =
        remember(still.receivedAt, config) {
            DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(still.receivedAt))
        }
    Surface(
        Modifier.align(Alignment.BottomStart).padding(10.dp),
        shape = CircleShape,
        color = Color(STAMP_BACKGROUND),
        contentColor = Color.White,
    ) {
        Text(
            stringResource(R.string.frame_stamp, time),
            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
private fun Loading(
    request: PreviewMode,
    cancel: () -> Unit,
) {
    LinearProgressIndicator(Modifier.fillMaxWidth())
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(if (request == PreviewMode.LIVE) R.string.preview_live_limit else R.string.preview_loading),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
        )
        TextButton(onClick = cancel) { Text(stringResource(R.string.cancel)) }
    }
}

@Composable
private fun Actions(
    card: CardState,
    act: CardActions,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TextButton(
            { act.preview(PreviewMode.STILL) },
            Modifier.weight(1f).heightIn(min = 48.dp),
            enabled = card.ready,
            contentPadding = PaddingValues(4.dp),
        ) {
            val empty = card.still == null
            val label = if (empty) R.string.card_tap else R.string.home_preview_refresh
            Glyph(if (empty) R.drawable.ic_still else R.drawable.ic_refresh, stringResource(label), CLOCK_ICON)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.card_still))
        }
        TextButton(
            { act.preview(PreviewMode.LIVE) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            enabled = card.ready,
            contentPadding = PaddingValues(4.dp),
        ) {
            Glyph(R.drawable.ic_time, stringResource(R.string.preview_live_limit), CLOCK_ICON)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.card_short))
        }
        if (card.lens == 0) {
            TextButton(
                act.tracking,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                enabled = card.ready,
                contentPadding = PaddingValues(4.dp),
            ) {
                Glyph(R.drawable.ic_person, stringResource(R.string.appliance_ai), CLOCK_ICON)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.card_ai))
            }
        }
    }
}

@Composable
private fun StreamPrompt(
    enabled: Boolean,
    open: () -> Unit,
) {
    val mint = Color(PREVIEW_MINT)
    val label = stringResource(R.string.card_open_live)
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(listOf(Color(PREVIEW_START), Color(PREVIEW_MIDDLE), Color(PREVIEW_END))))
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = open),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter =
                androidx.compose.ui.res
                    .painterResource(R.drawable.camera_finder),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds,
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                color = if (enabled) mint else Color.DarkGray,
                shape = CircleShape,
            ) {
                Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                    Glyph(R.drawable.ic_play, size = 24, color = Color(VIDEO_BACKGROUND))
                }
            }
            Text(stringResource(R.string.open_stream), color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
    }
}
