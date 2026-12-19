package myicsee.app

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import myicsee.app.camera.CameraSearch
import myicsee.app.camera.Candidate
import myicsee.app.camera.ManualConnection

private const val PORT_DIGITS = 5

/** XM reports a host, not necessarily a working ONVIF endpoint. Make the port a user choice. */
@Composable
internal fun XmSetup(
    camera: Candidate,
    busy: Boolean,
    choose: (Candidate?, String?) -> Unit,
) {
    var port by remember(camera) { mutableStateOf(if (camera.needsConfirmation) "" else "8899") }
    val endpoint =
        ManualConnection.onvif("${camera.host}:$port")?.copy(networkHandle = camera.networkHandle)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item {
            Panel {
                SectionHeading(R.drawable.ic_camera, camera.hint())
                Text(camera.host, style = MaterialTheme.typography.titleMedium)
                Detail(if (camera.needsConfirmation) R.string.onvif_hint_help else R.string.xm_port_help)
                OutlinedTextField(
                    port,
                    { if (it.length <= PORT_DIGITS && it.all(Char::isDigit)) port = it },
                    Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.onvif_port)) },
                    singleLine = true,
                    enabled = !busy,
                    shape = MaterialTheme.shapes.small,
                    isError = port.isNotEmpty() && endpoint == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                if (port.isNotEmpty() && endpoint == null) SetupError(R.string.setup_port_range)
                Button(
                    onClick = { endpoint?.let { choose(it, null) } },
                    enabled = !busy && endpoint != null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    shape = MaterialTheme.shapes.medium,
                ) { Text(stringResource(R.string.manual_next)) }
                val stream = ManualConnection.x3Stream(camera.host)
                if (stream != null) {
                    HorizontalDivider()
                    Detail(R.string.x3_video)
                    TextButton(onClick = { choose(null, stream) }, enabled = !busy) {
                        Text(stringResource(R.string.x3_rtsp))
                    }
                }
                TextButton(onClick = { choose(null, null) }) { Text(stringResource(R.string.nav_back)) }
            }
        }
    }
}

@Composable
internal fun SearchSummary(result: CameraSearch) {
    val method =
        when {
            !result.xmSent -> R.string.search_onvif_only
            !result.onvifSent -> R.string.search_xm_only
            else -> R.string.search_methods
        }
    Detail(method)
    if (result.onvifSent || result.xmSent) {
        Text(
            stringResource(R.string.search_verified, result.onvifVerified, result.xmVerified),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    if (result.xmRequests > 0) {
        Text(
            stringResource(R.string.search_xm_replies, result.xmRequests, result.xmReplyHosts),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    if (result.vpn) Detail(if (result.systemRoute) R.string.search_system else R.string.search_vpn)
    if (result.cameras.distinctBy { it.host }.size == 1) Detail(R.string.search_missing_camera)
}

internal fun Candidate.hint(): Int = if (needsConfirmation) R.string.onvif_hint else R.string.xm_hint
