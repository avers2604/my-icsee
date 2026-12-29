package myicsee.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import myicsee.app.camera.SavedCamera

/** One stable sort without changing camera identities or adding streams. */
internal fun orderCameras(saved: List<SavedCamera>, pin: String?): List<SavedCamera> {
    val index = saved.indexOfFirst { it.id == pin && !it.name.isNullOrBlank() }
    if (index <= 0) return saved
    return saved.toMutableList().apply { add(0, removeAt(index)) }
}

@Composable
internal fun CameraModes(
    live: Boolean,
    enabled: Boolean,
    canPair: Boolean,
    toggle: () -> Unit,
    pair: () -> Unit,
) {
    val s = MaterialTheme.colorScheme
    val scale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp)) {
        val tight = maxWidth.value / scale < 310
        val compact = maxWidth.value / scale < 236
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.weight(1f).clip(CircleShape).background(s.surfaceVariant.copy(alpha = .73f))
                    .selectableGroup().padding(horizontal = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (stream in listOf(true,false)) {
                    val isOn = live == stream
                    val label = stringResource(if (stream) R.string.home21_live else R.string.home21_still)
                    val announcement = if (isOn) label else stringResource(
                        if (stream) R.string.home_live_resume else R.string.home_live_pause,
                    )
                    val bg by animateColorAsState(if (isOn) s.primary else Color.Transparent, label = "mode")
                    val fg = if (isOn) s.onPrimary else s.onSurfaceVariant
                    Box(
                        Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape)
                            .semantics { contentDescription = announcement }
                            .selectable(selected = isOn, enabled = enabled, role = Role.Tab) { if (!isOn) toggle() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(CircleShape)
                                .background(bg).heightIn(min = 42.dp).padding(horizontal = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!compact) Glyph(if (stream) R.drawable.ic_feed21 else R.drawable.ic_still, size = 18, color = fg)
                            Text(label, color = fg, style = MaterialTheme.typography.labelLarge,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (canPair) {
                val label = stringResource(R.string.wall_open)
                Surface(shape = CircleShape, color = s.surfaceContainerHigh) {
                    Row(
                        Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)
                            .clickable(enabled, role = Role.Button, onClick = pair)
                            .padding(horizontal = if (tight) 9.dp else 13.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Glyph(R.drawable.ic_wall, label, size = 20, color = s.primary)
                        if (!tight) Text(stringResource(R.string.home21_pair), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}
