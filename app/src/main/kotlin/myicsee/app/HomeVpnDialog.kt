package myicsee.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myicsee.app.camera.ConnectLan
import myicsee.app.camera.HomeVpn
import myicsee.app.camera.PairedRoutes
import myicsee.app.camera.SavedCamera

/** No probe or credential exchange when opening this dialog. */
@Composable
internal fun HomeVpnDialog(
    record: SavedCamera,
    selected: Boolean,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val peer = remember(record) { ConnectLan.parsePrivateV4(record.host) }
    var revision by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val candidate =
        remember(record, revision) { runCatching { peer?.let { HomeVpn.candidate(context, it) } }.getOrNull() }
    val state = remember(record, revision) { routeState(context, candidate) }

    val home = remember(record, revision) { peer?.let { PairedRoutes.visible(context, it) } }

    fun save(
        useVpn: Boolean,
        paired: Boolean = false,
    ) {
        if (saving) return
        saving = true
        scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    if (paired && home != null && candidate != null) {
                        runCatching { PairedRoutes.approve(context, record.id, home, candidate) }.getOrDefault(false)
                    } else {
                        changeRoute(context, record, useVpn, candidate)
                    }
                }
            saving = false
            if (result) {
                onClose()
            } else {
                failed = true
                revision++
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onClose() },
        title = { Text(stringResource(R.string.home_vpn_name)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(record.name.orEmpty(), style = MaterialTheme.typography.titleMedium)
                RouteNotice(failed, candidate, state)
                Text(stringResource(R.string.home_vpn_help))
                AutoRoutes(home != null && candidate != null, !saving) { save(true, true) }
                if (selected) {
                    TextButton(onClick = { save(false) }, enabled = !saving) {
                        Text(stringResource(R.string.home_vpn_local))
                    }
                }
            }
        },
        confirmButton = {
            if (candidate == null) {
                TextButton(onClick = {
                    failed = false
                    revision++
                }, enabled = !saving) {
                    Text(stringResource(R.string.home_vpn_refresh))
                }
            } else {
                TextButton(onClick = { save(true) }, enabled = !saving) {
                    Text(stringResource(R.string.home_vpn_confirm))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onClose, enabled = !saving) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

private fun vpnActive(context: Context): Boolean =
    runCatching {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        manager?.getNetworkCapabilities(manager.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }.getOrDefault(false)

private fun changeRoute(
    context: Context,
    record: SavedCamera,
    useVpn: Boolean,
    candidate: HomeVpn.Pin?,
): Boolean =
    runCatching {
        if (useVpn) {
            val peer = ConnectLan.parsePrivateV4(record.host)
            candidate != null && peer != null && HomeVpn.confirm(context, record.id, peer, candidate)
        } else {
            HomeVpn.local(context, record.id)
        }
    }.getOrDefault(false)

private fun routeState(
    context: Context,
    candidate: HomeVpn.Pin?,
) = when {
    candidate != null -> R.string.home_vpn_route
    vpnActive(context) -> R.string.home_vpn_missing
    else -> R.string.home_vpn_inactive
}

@Composable
private fun AutoRoutes(
    available: Boolean,
    enabled: Boolean,
    approve: () -> Unit,
) {
    Text(stringResource(R.string.route_auto), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.route_auto_help))
    if (available) {
        TextButton(onClick = approve, enabled = enabled) { Text(stringResource(R.string.route_confirm_both)) }
    } else {
        Text(stringResource(R.string.route_no_local), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun RouteNotice(
    failed: Boolean,
    candidate: HomeVpn.Pin?,
    state: Int,
) {
    val colors = MaterialTheme.colorScheme
    Text(
        stringResource(if (failed) R.string.home_vpn_failed else state),
        color = if (failed || candidate == null) colors.error else colors.primary,
    )
}
