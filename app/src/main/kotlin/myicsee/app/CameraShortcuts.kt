package myicsee.app

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import myicsee.app.camera.CameraShortcut

internal const val QUICK_ROW_DP = 48

@Composable
internal fun CameraShortcuts(
    card: CardState,
    playing: Boolean,
    open: (CameraShortcut) -> Unit,
    network: () -> Unit,
) {
    val tools = CameraShortcut.entries.filter { it.offered(card.lens, card.record.onvif) }
    val name = card.record.name.orEmpty()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth.value / (tools.size + 1)
        val scale = LocalDensity.current.fontScale
        val withText = width >= 80 * scale
        val withIcon = !withText || width >= 24 + 74 * scale
        Row(Modifier.fillMaxWidth()) {
            tools.forEach { tool ->
                val pan = tool == CameraShortcut.PAN
                QuickButton(
                    if (pan) R.drawable.ic_ptz else R.drawable.ic_bulb,
                    if (pan) R.string.quick23_pan else R.string.quick23_light,
                    stringResource(if (pan) R.string.quick23_pan_camera else R.string.quick23_light_camera, name),
                    playing && card.ready, withText, withIcon,
                ) { open(tool) }
            }
            QuickButton(
                R.drawable.ic_wifi, R.string.quick23_network,
                stringResource(R.string.quick23_network_camera, name), card.ready, withText, withIcon, network,
            )
        }
    }
}

@Composable
private fun RowScope.QuickButton(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    description: String,
    enabled: Boolean,
    withText: Boolean,
    withIcon: Boolean,
    click: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.weight(1f).height(QUICK_ROW_DP.dp),
        onClick = click,
        enabled = enabled,
        color = scheme.surface,
        contentColor = if (enabled) scheme.primary else scheme.onSurface.copy(alpha = .38f),
    ) {
        Row(
            Modifier.clearAndSetSemantics { contentDescription = description; role = Role.Button },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            if (withIcon) Glyph(icon, size = 19)
            if (withText) Text(stringResource(label), style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
