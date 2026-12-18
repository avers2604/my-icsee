package myicsee.app

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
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

internal data class PreviewStill(val bitmap: Bitmap, val receivedAt: Long)

@Composable
internal fun CameraCard(
    record: SavedCamera, lens: Int, still: PreviewStill?, failed: Boolean,
    request: PreviewMode?, interval: Int?, enabled: Boolean, debug: Boolean,
    switch: (Int) -> Unit, preview: (PreviewMode) -> Unit,
    toggleAuto: () -> Unit, cancel: () -> Unit,
    open: () -> Unit, diagnose: () -> Unit, rename: () -> Unit, remove: () -> Unit,
    player: @Composable () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val usable = record.name != null
    val ready = enabled && usable
    var menu by remember(lens, enabled) { mutableStateOf(false) }
    Surface(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = MaterialTheme.shapes.small, color = scheme.primaryContainer) {
                    Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                        Glyph(R.drawable.ic_camera, color = scheme.primary)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(record.name ?: stringResource(R.string.unreadable), style = MaterialTheme.typography.titleMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    record.host?.let {
                        val suffix = if (record.onvif) "ONVIF" else stringResource(R.string.stream_only)
                        Text("$it  ·  $suffix", color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Box {
                    IconButton(onClick = { menu = true }, enabled = enabled) {
                        Glyph(R.drawable.ic_more, stringResource(R.string.camera_menu))
                    }
                    DropdownMenu(menu, onDismissRequest = { menu = false }) {
                        @Composable fun action(label: Int, icon: Int, f: () -> Unit) {
                            val color = if (label == R.string.remove) scheme.error else scheme.onSurface
                            DropdownMenuItem(text = { Text(stringResource(label), color = color) },
                                leadingIcon = { Glyph(icon, color = color) }, onClick = { menu = false; f() })
                        }
                        if (usable) {
                            if (record.onvif) action(R.string.card_jpeg, R.drawable.ic_still) { preview(PreviewMode.JPEG) }
                            action(if (interval == null) R.string.preview_auto_start else R.string.preview_auto_stop,
                                R.drawable.ic_time, toggleAuto)
                            action(R.string.rename_camera, R.drawable.ic_edit, rename)
                            if (debug) action(R.string.hevc_diag_open, R.drawable.ic_settings, diagnose)
                            HorizontalDivider()
                        }
                        action(R.string.remove, R.drawable.ic_trash, remove)
                    }
                }
            }
            if (!usable) return@Column
            if (record.dualLens) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (n in 0..1) {
                        FilterChip(selected = lens == n, enabled = enabled, onClick = { if (lens != n) switch(n) },
                            label = { Text(stringResource(R.string.card_lens, n + 1)) }, modifier = Modifier.weight(1f))
                    }
                }
            }
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(MaterialTheme.shapes.medium)
                .background(Color(0xFF080F17)), contentAlignment = Alignment.Center) {
                when {
                    request != null -> player()
                    still != null -> {
                        val label = stringResource(R.string.camera_preview)
                        Image(still.bitmap.asImageBitmap(), stringResource(R.string.home_preview_frame),
                            contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()
                                .clickable(enabled = ready, role = Role.Button, onClickLabel = label, onClick = open))
                        val config = LocalConfiguration.current
                        val time = remember(still.receivedAt, config) {
                            DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(still.receivedAt))
                        }
                        Surface(Modifier.align(Alignment.BottomStart).padding(10.dp), shape = CircleShape,
                            color = Color(0xCF08131C), contentColor = Color.White) {
                            Text(stringResource(R.string.frame_stamp, time), Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    else -> SnapshotPrompt(ready) { preview(PreviewMode.STILL) }
                }
                if (interval != null && request == null) {
                    Surface(modifier = Modifier.align(Alignment.TopEnd).padding(10.dp), shape = CircleShape,
                        onClick = toggleAuto, enabled = enabled, color = scheme.primaryContainer) {
                        Row(Modifier.padding(horizontal = 12.dp).heightIn(min = 40.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stringResource(R.string.card_auto, interval), style = MaterialTheme.typography.labelMedium)
                            Glyph(R.drawable.ic_close, stringResource(R.string.preview_auto_stop), 16)
                        }
                    }
                }
            }
            if (failed) Text(stringResource(R.string.home_preview_failed), color = scheme.error, style = MaterialTheme.typography.bodySmall)
            if (request != null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(if (request == PreviewMode.LIVE) R.string.preview_live_limit else R.string.preview_loading),
                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = cancel) { Text(stringResource(R.string.cancel)) }
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(open, Modifier.weight(1f).heightIn(min = 48.dp), enabled = ready,
                        shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(8.dp)) {
                        Glyph(R.drawable.ic_play, size = 17)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.open_stream))
                    }
                    FilledTonalButton({ preview(PreviewMode.LIVE) }, enabled = ready, modifier = Modifier.heightIn(min = 48.dp),
                        shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = scheme.surfaceVariant, contentColor = scheme.onSurface)) {
                        Glyph(R.drawable.ic_time, stringResource(R.string.preview_live_limit), 18)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.card_short))
                    }
                    IconButton(onClick = { preview(PreviewMode.STILL) }, enabled = ready) {
                        Glyph(R.drawable.ic_refresh, stringResource(R.string.home_preview_refresh))
                    }
                }
            }
        }
    }
}

@Composable
private fun SnapshotPrompt(enabled: Boolean, load: () -> Unit) {
    val mint = Color(0xFF78EDD3)
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF123C43), Color(0xFF142538), Color(0xFF182A49))))
        .clickable(enabled = enabled, role = Role.Button, onClick = load), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val width = 1.dp.toPx()
            for (i in 1..6) {
                drawCircle(mint.copy(alpha = .09f), radius = size.height * (.32f + i * .12f),
                    center = Offset(size.width * .92f, size.height * .95f), style = Stroke(width))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(color = Color(0xFF173F45), shape = CircleShape, border = BorderStroke(1.dp, mint.copy(alpha = .3f))) {
                Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) {
                    Glyph(R.drawable.ic_still, size = 26, color = mint)
                }
            }
            Text(stringResource(R.string.card_tap), color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
    }
}
