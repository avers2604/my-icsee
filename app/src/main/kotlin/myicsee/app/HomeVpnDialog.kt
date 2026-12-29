package myicsee.app

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myicsee.app.camera.ConnectLan
import myicsee.app.camera.HomeVpn
import myicsee.app.camera.PairedRoutes
import myicsee.app.camera.SavedCamera

/** Choices describe a preference. Only an explicit confirmation can authorize a new route. */
internal enum class NetworkChoice(@StringRes val label: Int, @StringRes val hint: Int, @StringRes val action: Int) {
    LOCAL(R.string.route23_local, R.string.route23_local_note, R.string.route23_confirm_local),
    VPN(R.string.home_vpn_badge, R.string.route23_vpn_note, R.string.home_vpn_confirm),
    AUTO(R.string.route_auto, R.string.route23_auto_note, R.string.route_confirm_both);

    fun available(local: Boolean, vpn: Boolean): Boolean = when (this) {
        LOCAL -> true
        VPN -> vpn
        AUTO -> local && vpn
    }

    companion object {
        fun current(vpn: Boolean, paired: Boolean) = when {
            !vpn -> LOCAL
            paired -> AUTO
            else -> VPN
        }
    }
}

/** Read Android route information only. No probe, authorization or credential exchange on open. */
@Composable
internal fun HomeVpnDialog(
    record: SavedCamera,
    selected: Boolean,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val peer = remember(record) { ConnectLan.parsePrivateV4(record.host) }
    val current = remember(record, selected) {
        NetworkChoice.current(selected, PairedRoutes.enabled(context, record.id))
    }
    var choice by remember(record, current) { mutableStateOf(current) }
    var revision by remember(record) { mutableIntStateOf(0) }
    var saving by remember(record) { mutableStateOf(false) }
    var failure by remember(record) { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, record) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) revision++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val candidate = remember(record, revision) {
        runCatching { peer?.let { HomeVpn.candidate(context, it) } }.getOrNull()
    }
    val home = remember(record, revision) { peer?.let { PairedRoutes.visible(context, it) } }
    val vpn = remember(record, revision) { vpnActive(context) }
    val ready = choice.available(home != null, candidate != null)
    val noChange = current == NetworkChoice.LOCAL && choice == current

    fun save() {
        if (saving || !ready) return
        if (noChange) {
            onClose()
            return
        }
        saving = true
        val request = choice
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    when (request) {
                        NetworkChoice.AUTO -> home != null && candidate != null &&
                            PairedRoutes.approve(context, record.id, home, candidate)
                        NetworkChoice.VPN -> peer != null && candidate != null &&
                            HomeVpn.confirm(context, record.id, peer, candidate)
                        NetworkChoice.LOCAL -> HomeVpn.local(context, record.id)
                    }
                }.getOrDefault(false)
            }
            saving = false
            if (result) onClose() else {
                failure = R.string.home_vpn_failed
                revision++
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onClose() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.route23_title))
                    Text(record.name.orEmpty(), style = MaterialTheme.typography.titleMedium)
                }
                IconButton(onClick = { revision++; failure = 0 }, enabled = !saving) {
                    Glyph(R.drawable.ic_refresh, stringResource(R.string.route23_check))
                }
            }
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RouteStatus(home != null, vpn, candidate != null)
                Column(Modifier.selectableGroup()) {
                    NetworkChoice.entries.forEach { option ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .selectable(choice == option, enabled = !saving, role = Role.RadioButton) {
                                    choice = option
                                    failure = 0
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            RadioButton(selected = choice == option, onClick = null, enabled = !saving)
                            Column {
                                Text(stringResource(option.label), style = MaterialTheme.typography.titleSmall)
                                if (current == option) Text(stringResource(R.string.route23_confirmed),
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
                Text(stringResource(choice.hint))
                if (choice == NetworkChoice.AUTO && ready) Text(stringResource(R.string.route23_pair_note))
                if (choice != NetworkChoice.LOCAL && candidate == null && vpn) {
                    Text(stringResource(R.string.home_vpn_missing))
                }
                if (failure != 0) Text(stringResource(failure), color = MaterialTheme.colorScheme.error)
                TextButton(enabled = !saving, onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
                        .onFailure { failure = R.string.route23_vpn_unavailable }
                }) { Text(stringResource(R.string.route23_vpn_settings)) }
            }
        },
        confirmButton = {
            Button(onClick = ::save, enabled = !saving && ready) {
                Text(stringResource(if (noChange) android.R.string.ok else choice.action))
            }
        },
        dismissButton = {
            TextButton(onClick = onClose, enabled = !saving) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

@Composable
private fun RouteStatus(local: Boolean, vpn: Boolean, route: Boolean) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(if (local) R.string.route23_wifi_ready else R.string.route23_wifi_missing),
                style = MaterialTheme.typography.labelLarge,
                color = if (local) colors.primary else colors.onSurfaceVariant,
            )
            Text(
                stringResource(when {
                    route -> R.string.route23_vpn_ready
                    vpn -> R.string.route23_vpn_missing
                    else -> R.string.route23_vpn_off
                }),
                style = MaterialTheme.typography.labelLarge,
                color = if (route) colors.primary else colors.onSurfaceVariant,
            )
        }
    }
}

private fun vpnActive(context: Context): Boolean =
    runCatching {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        manager?.getNetworkCapabilities(manager.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }.getOrDefault(false)
