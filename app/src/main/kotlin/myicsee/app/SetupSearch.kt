package myicsee.app

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import myicsee.app.camera.CameraSearch
import myicsee.app.camera.Candidate
import java.net.URI

@Composable
internal fun SearchPanel(
    result: CameraSearch?,
    busy: Boolean,
    message: Int,
    search: () -> Unit,
) {
    val found =
        result
            ?.cameras
            .orEmpty()
            .distinctBy { it.host }
            .size
    Panel {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SetupGlyph(R.drawable.ic_wifi)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.find_lan),
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                )
                if (busy) {
                    SearchStatus(stringResource(R.string.scanning))
                } else if (result != null && found > 0) {
                    SearchStatus(stringResource(R.string.search_counts, found, result.responders))
                }
            }
            if (!busy && found > 0) {
                FilledTonalIconButton(onClick = search, modifier = Modifier.size(48.dp)) {
                    Glyph(R.drawable.ic_refresh, stringResource(R.string.discover))
                }
            }
        }
        when {
            busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
            message != 0 -> SetupError(message)
            result == null -> Detail(R.string.find_hint)
            found == 0 -> Detail(R.string.empty)
        }
        if (!busy && found == 0) {
            Button(
                onClick = search,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                shape = MaterialTheme.shapes.medium,
            ) {
                Glyph(R.drawable.ic_search, size = 20)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.discover))
            }
        }
    }
}

@Composable
private fun SearchStatus(label: String) {
    Text(
        label,
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
internal fun SetupError(
    @StringRes message: Int,
) {
    Text(
        stringResource(message),
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
internal fun FoundCamera(
    camera: Candidate,
    select: () -> Unit,
) {
    Surface(onClick = select, shape = MaterialTheme.shapes.medium) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SetupGlyph(R.drawable.ic_camera, camera.needsPort)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(camera.host, style = MaterialTheme.typography.titleMedium)
                Text(
                    camera.protocolLabel(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Glyph(R.drawable.ic_right, stringResource(R.string.configure), color = MaterialTheme.colorScheme.outline)
        }
    }
}

// Show non-standard service paths to distinguish multiple endpoints at the same host.
// The full verified address remains visible before consenting to any local request.
@Composable
private fun Candidate.protocolLabel(): String {
    if (needsPort) return stringResource(hint())
    val serviceUri = runCatching { URI(service) }.getOrNull() ?: return service
    val https = serviceUri.scheme == "https"
    val port = serviceUri.port.takeIf { it > 0 } ?: if (https) HTTPS else HTTP
    val label = stringResource(R.string.setup_onvif_port, port) + if (https) " · HTTPS" else ""
    return if (serviceUri.path == "/onvif/device_service") label else "$label · ${serviceUri.path}"
}

private const val CHEVRON_TURN = 90f
private const val HTTP = 80
private const val HTTPS = 443

@Composable
private fun SetupGlyph(
    @DrawableRes icon: Int,
    secondary: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = if (secondary) scheme.secondaryContainer else scheme.primaryContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            Glyph(icon, color = if (secondary) scheme.onSecondaryContainer else scheme.onPrimaryContainer)
        }
    }
}

@Composable
internal fun SearchReport(result: CameraSearch) {
    var expanded by remember(result) { mutableStateOf(false) }
    Surface(shape = MaterialTheme.shapes.medium) {
        Column {
            Disclosure(
                R.drawable.ic_settings,
                R.string.setup_report,
                if (result.vpn) R.string.setup_vpn else null,
                expanded,
            ) { expanded = !expanded }
            if (expanded) {
                Column(
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HorizontalDivider()
                    SearchSummary(result)
                }
            }
        }
    }
}

@Composable
internal fun Disclosure(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    @StringRes note: Int?,
    expanded: Boolean,
    toggle: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val state = stringResource(if (expanded) R.string.setup_expanded else R.string.setup_collapsed)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = toggle)
            .semantics { stateDescription = state }
            .padding(vertical = 12.dp, horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(icon, color = scheme.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
            if (note != null) {
                Text(stringResource(note), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
        Box(Modifier.rotate(if (expanded) -CHEVRON_TURN else CHEVRON_TURN)) {
            Glyph(R.drawable.ic_right, size = 18, color = scheme.onSurfaceVariant)
        }
    }
}
