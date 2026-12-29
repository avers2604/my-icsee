package myicsee.app

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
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
    val found = result?.cameras.orEmpty().distinctBy { it.host }.size
    val hasResults = !busy && found > 0
    val initial = !busy && message == 0 && result == null
    Panel {
        if (hasResults) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(R.string.setup21_continue),
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    SearchStatus(stringResource(R.string.search_counts, found, requireNotNull(result).responders))
                }
                FilledTonalIconButton(onClick = search, modifier = Modifier.size(48.dp)) {
                    Glyph(R.drawable.ic_refresh, stringResource(R.string.discover))
                }
            }
        } else {
            if (initial || busy) SearchBeacon()
            Text(
                stringResource(if (result != null && !busy && message == 0) R.string.setup21_missing else R.string.find_lan),
                Modifier.fillMaxWidth().semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
        }
        when {
            busy -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                SearchStatus(stringResource(R.string.scanning))
            }
            message != 0 -> {
                SetupError(message)
                NetworkCorrection(message)
            }
            !hasResults -> Text(
                stringResource(if (initial) R.string.setup21_scan else R.string.setup21_check),
                Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (!busy && !hasResults) {
            Button(
                onClick = search,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                shape = MaterialTheme.shapes.medium,
            ) {
                Glyph(if (initial) R.drawable.ic_search else R.drawable.ic_refresh, size = 20)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(if (initial) R.string.discover else R.string.setup21_again),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun SearchBeacon() {
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(100.dp)) {
            drawCircle(scheme.primary.copy(alpha = .06f))
            drawCircle(scheme.primary.copy(alpha = .20f), radius = 49.dp.toPx(), style = Stroke(1.dp.toPx()))
            drawCircle(scheme.primary.copy(alpha = .34f), radius = 38.dp.toPx(), style = Stroke(1.dp.toPx()))
            drawCircle(scheme.primary, radius = 27.dp.toPx())
        }
        Glyph(R.drawable.ic_wifi, size = 30, color = scheme.onPrimary)
    }
}

@Composable
private fun NetworkCorrection(message: Int) {
    val context = LocalContext.current
    val (label, intent) = when (message) {
        R.string.discovery_no_lan, R.string.discovery_no_ipv4, R.string.discovery_changed ->
            R.string.setup21_settings to Intent(Settings.ACTION_WIFI_SETTINGS)
        R.string.discovery_denied, R.string.lan_needed ->
            R.string.setup21_access to Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            )
        else -> return
    }
    if (intent.resolveActivity(context.packageManager) != null) {
        TextButton(
            onClick = { runCatching { context.startActivity(intent) } },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(stringResource(label), textAlign = TextAlign.Center) }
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
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.error.copy(alpha = .10f), MaterialTheme.shapes.small)
            .padding(12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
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
