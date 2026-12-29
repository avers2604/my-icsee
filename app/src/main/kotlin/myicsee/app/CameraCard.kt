package myicsee.app

import android.content.Intent
import android.graphics.Bitmap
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
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import myicsee.app.camera.CardPreviewView
import myicsee.app.camera.CameraShortcut
import myicsee.app.camera.CloudRouter
import myicsee.app.camera.HomeVpn
import myicsee.app.camera.PairedRoutes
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
    val pinned: Boolean = false,
) {
    val ready get() = enabled && record.name != null
}

internal data class CardActions(
    val switch: (Int) -> Unit,
    val preview: (PreviewMode) -> Unit,
    val toggleAuto: () -> Unit,
    val cancel: () -> Unit,
    val open: () -> Unit,
    val archive: () -> Unit,
    val shortcut: (CameraShortcut) -> Unit,
    val pin: () -> Unit,
    val diagnose: () -> Unit,
    val rename: () -> Unit,
    val remove: () -> Unit,
    val tracking: () -> Unit,
)

@Composable
internal fun CameraCard(
    card: CardState,
    act: CardActions,
    preview: CardPreviewView?,
    live: HomePicture?,
    player: @Composable () -> Unit,
) {
    if (live != null && card.record.name != null && card.record.host != null) {
        HomeLiveCard(card, act, live) { card.Options(act, live.editRoute, true) }
        return
    }
    val scheme = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.large, color = scheme.surface) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val context = LocalContext.current
            var vpnDialog by remember(card.record.id) { mutableStateOf(false) }
            val vpnOnly = remember(card.record.id, vpnDialog) { HomeVpn.selected(context, card.record.id) }
            card.Header(act) { vpnDialog = true }
            if (vpnOnly) {
                Text(
                    stringResource(
                        if (PairedRoutes.enabled(
                                context,
                                card.record.id,
                            )
                        ) {
                            R.string.route_auto_badge
                        } else {
                            R.string.home_vpn_badge
                        },
                    ),
                    color = scheme.primary,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            if (vpnDialog) HomeVpnDialog(card.record, vpnOnly) { vpnDialog = false }
            if (card.record.name != null) {
                if (card.record.dualLens) LensPicker(card.lens, card.enabled, act.switch)
                card.Picture(act, preview, player)
                if (card.failed) {
                    Text(
                        stringResource(R.string.home_preview_failed),
                        color = scheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (card.request != null) Loading(card.request, preview, act.cancel) else Actions(card, act)
            }
        }
    }
}

@Composable
private fun CardState.Header(
    act: CardActions,
    vpn: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (pinned) Glyph(R.drawable.ic_pin21, stringResource(R.string.home21_pinned), 16, scheme.primary)
                Text(
                    record.name ?: stringResource(R.string.unreadable),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (ready || record.name != null) {
                val text =
                    if (record.dualLens) R.string.home21_two
                    else if (record.onvif) R.string.home21_still
                    else R.string.stream_only
                Text(stringResource(text), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
        if (record.name != null) ArchiveButton(this@Header, act)
        Options(act, vpn)
    }
}

@Composable
private fun CardState.Options(
    act: CardActions,
    vpn: () -> Unit,
    live: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    var menu by remember(lens, enabled) { mutableStateOf(false) }
    var details by remember(record.id) { mutableStateOf(false) }
    if (details) {
        AlertDialog(
            onDismissRequest = { details = false },
            title = { Text(record.name.orEmpty()) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(record.host.orEmpty())
                    Text(if (record.onvif) "ONVIF · RTSP" else stringResource(R.string.stream_only))
                    if (record.dualLens) Text(stringResource(R.string.home21_two))
                }
            },
            confirmButton = { TextButton({ details = false }) { Text(stringResource(android.R.string.ok)) } },
        )
    }
    Box {
        IconButton(onClick = { menu = true }, enabled = enabled) {
            Glyph(R.drawable.ic_more, record.name?.let { stringResource(R.string.home21_more, it) } ?: stringResource(R.string.camera_menu))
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
                action(if (pinned) R.string.home21_unpin else R.string.home21_pin, R.drawable.ic_pin21, act.pin)
                action(R.string.player_archive, R.drawable.ic_archive, act.archive)
                if (live) {
                    if (lens == 0) action(R.string.appliance_ai, R.drawable.ic_person, act.tracking)
                } else {
                    if (record.onvif) {
                        action(R.string.card_jpeg, R.drawable.ic_still) { act.preview(PreviewMode.JPEG) }
                    }
                    action(
                        if (interval == null) R.string.preview_auto_start else R.string.preview_auto_stop,
                        R.drawable.ic_time,
                        act.toggleAuto,
                    )
                }
                action(R.string.home21_detail, R.drawable.ic_camera) { details = true }
                action(R.string.home_vpn_name, R.drawable.ic_wifi, vpn)
                action(R.string.cloud_title, R.drawable.ic_cloud_link) {
                    context.startActivity(
                        Intent(context, CloudSettingsActivity::class.java).putExtra(CloudRouter.ID, record.id),
                    )
                }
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
    preview: CardPreviewView?,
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
            request != null -> {
                player()
                if (request == PreviewMode.LIVE && preview != null) {
                    ExpandPreview(preview, act.open)
                }
            }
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
private fun ExpandPreview(
    preview: CardPreviewView,
    open: () -> Unit,
) {
    val expand = stringResource(R.string.card_open_live)
    Box(
        Modifier.fillMaxSize().clickable(role = Role.Button, onClickLabel = expand) {
            preview.cancelPreview()
            open()
        },
    ) {
        Surface(
            Modifier.align(Alignment.TopEnd).padding(10.dp),
            shape = CircleShape,
            color = Color(STAMP_BACKGROUND),
            contentColor = Color.White,
        ) {
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                Glyph(R.drawable.ic_expand, expand)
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
    preview: CardPreviewView?,
    cancel: () -> Unit,
) {
    if (request == PreviewMode.LIVE && preview != null && preview.liveSeconds > 0) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.card_live_left, preview.liveSeconds),
                Modifier.weight(1f).padding(start = 6.dp),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
            )
            if (!preview.extended) {
                TextButton(onClick = preview::extendLive) { Text(stringResource(R.string.card_live_more)) }
            }
            IconButton(onClick = cancel) { Glyph(R.drawable.ic_close, stringResource(R.string.wall_stop)) }
        }
        return
    }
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
