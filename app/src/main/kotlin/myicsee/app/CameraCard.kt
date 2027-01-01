package myicsee.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import myicsee.app.camera.CameraShortcut
import myicsee.app.camera.CameraVault
import myicsee.app.camera.CloudProvider
import myicsee.app.camera.HomeVpn
import myicsee.app.camera.SavedCamera
import myicsee.app.camera.SdkEntry

internal const val DIRECT_XM_CARD = SdkEntry.enabled && !CloudProvider.AVAILABLE

internal data class CardState(
    val record: SavedCamera,
    val lens: Int,
    val enabled: Boolean,
    val debug: Boolean,
    val pinned: Boolean = false,
) {
    val readable get() = !record.name.isNullOrBlank() && !record.host.isNullOrBlank()
    val ready get() = enabled && readable
}

internal data class CardActions(
    val switch: (Int) -> Unit,
    val open: () -> Unit,
    val archive: () -> Unit,
    val xmControls: () -> Unit,
    val xmLink: () -> Unit,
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
    live: HomePicture,
) {
    val menu = remember(card.record.id, card.lens, card.enabled, card.readable) { mutableStateOf(false) }
    if (card.readable) {
        HomeLiveCard(card, act, live, openOptions = { if (card.ready) menu.value = true }) {
            card.Options(act, live.editRoute, menu)
        }
    } else {
        // Keep removal available for an unreadable vault entry, without starting a stream.
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 2.dp).heightIn(min = 54.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.unreadable),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                )
                card.Options(act, live.editRoute, menu)
            }
        }
    }
}

@Composable
private fun CardState.Options(
    act: CardActions,
    vpn: () -> Unit,
    expanded: MutableState<Boolean>,
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    var menu by expanded
    var details by remember(record.id) { mutableStateOf(false) }
    var routeNotice by remember(record.id) { mutableStateOf(false) }
    if (routeNotice) {
        AlertDialog(
            onDismissRequest = { routeNotice = false },
            title = { Text(stringResource(R.string.camera26_configure)) },
            text = { Text(stringResource(R.string.xm25_vpn)) },
            confirmButton = {
                TextButton(onClick = { routeNotice = false; vpn() }, enabled = ready) {
                    Text(stringResource(R.string.home_vpn_name))
                }
            },
            dismissButton = {
                TextButton(onClick = { routeNotice = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    if (details) {
        // Only check for a previous link on demand. Never copy a serial into the feed.
        var linked by remember(record.id) { mutableStateOf(false) }
        if (DIRECT_XM_CARD) {
            LaunchedEffect(record.id) {
                linked = withContext(Dispatchers.IO) {
                    val vault = CameraVault(context)
                    vault.read(record.id)?.let { vault.cloud.find(it) } != null
                }
            }
        }
        AlertDialog(
            onDismissRequest = { details = false },
            title = { Text(record.name.orEmpty()) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(record.host.orEmpty())
                    Text(if (record.onvif) "ONVIF · RTSP" else stringResource(R.string.stream_only))
                    if (record.dualLens) Text(stringResource(R.string.home21_two))
                    if (linked) {
                        TextButton(onClick = { details = false; act.xmLink() }, enabled = ready) {
                            Text(stringResource(R.string.xm25_serial))
                        }
                    }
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
                        if (menu && enabled) {
                            menu = false
                            f()
                        }
                    },
                )
            }
            if (readable) {
                action(if (pinned) R.string.home21_unpin else R.string.home21_pin, R.drawable.ic_pin21, act.pin)
                if (DIRECT_XM_CARD && lens == 0) {
                    action(R.string.camera26_configure, R.drawable.ic_settings) {
                        if (HomeVpn.selected(context, record.id)) routeNotice = true else act.xmControls()
                    }
                }
                action(R.string.player_archive, R.drawable.ic_archive, act.archive)
                if (lens == 0) action(R.string.appliance_ai, R.drawable.ic_person, act.tracking)
                action(R.string.home21_detail, R.drawable.ic_camera) { details = true }
                action(R.string.home_vpn_name, R.drawable.ic_wifi, vpn)
                if (!DIRECT_XM_CARD) action(R.string.cloud_title, R.drawable.ic_cloud_link, act.xmLink)
                action(R.string.rename_camera, R.drawable.ic_edit, act.rename)
                if (debug) action(R.string.hevc_diag_open, R.drawable.ic_settings, act.diagnose)
                HorizontalDivider()
            }
            action(R.string.remove, R.drawable.ic_trash, act.remove)
        }
    }
}
