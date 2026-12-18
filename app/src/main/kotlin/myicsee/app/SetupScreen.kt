package myicsee.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import myicsee.app.camera.*
import myicsee.core.HomeOperationGate
import myicsee.core.LensPair

internal typealias Operation = (Int, suspend (HomeOperationGate.Ticket) -> Unit) -> Unit

@Composable
internal fun SetupScreen(model: HomeViewModel, busy: Boolean, message: Int, operation: Operation) {
    var cameras by remember { mutableStateOf(emptyList<Candidate>()) }
    var candidate by remember { mutableStateOf<Candidate?>(null) }
    var stream by remember { mutableStateOf<String?>(null) }
    var searched by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    fun choose(device: Candidate?, address: String?) {
        focus.clearFocus()
        model.clearMessage()
        candidate = device
        stream = address
    }
    val target = candidate
    val manual = stream
    if (target != null || manual != null) {
        BackHandler(enabled = !busy) { choose(null, null) }
        Credentials(model, target, manual, busy, message, operation) { choose(null, null) }
        return
    }

    var direct by remember { mutableStateOf(false) }
    var raw by remember { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Panel {
                SectionHeading(R.drawable.ic_wifi, R.string.find_lan)
                Detail(R.string.find_hint)
                Button(enabled = !busy, onClick = {
                    focus.clearFocus()
                    searched = false
                    cameras = emptyList()
                    operation(R.string.error) { ticket ->
                        cameras = model.discover(ticket).distinctBy { it.host }
                        searched = true
                    }
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), shape = MaterialTheme.shapes.medium) {
                    Glyph(R.drawable.ic_search, size = 20)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(if (busy) R.string.scanning else R.string.discover))
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message != 0) Text(stringResource(message), color = MaterialTheme.colorScheme.error)
                if (searched) Detail(if (cameras.isEmpty()) R.string.empty else R.string.found)
            }
        }
        items(cameras, key = { it.host }) { camera ->
            Surface(onClick = { choose(camera, null) }, enabled = !busy, shape = MaterialTheme.shapes.medium) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Glyph(R.drawable.ic_camera, color = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f)) {
                        Text(camera.host, style = MaterialTheme.typography.titleMedium)
                        Text(camera.service, style = MaterialTheme.typography.bodySmall)
                    }
                    Glyph(R.drawable.ic_right, stringResource(R.string.configure))
                }
            }
        }
        item {
            Panel {
                SectionHeading(R.drawable.ic_edit, R.string.manual_title)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (rtsp in listOf(false, true)) {
                        FilterChip(direct == rtsp, onClick = {
                            if (rtsp != direct) { direct = rtsp; invalid = false; raw = "" }
                        }, label = { Text(if (rtsp) "RTSP" else "ONVIF") }, enabled = !busy)
                    }
                }
                Detail(if (direct) R.string.manual_stream_hint else R.string.manual_hint)
                OutlinedTextField(raw, { raw = it.take(513); invalid = false }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.manual_url)) }, enabled = !busy, singleLine = true,
                    placeholder = { Text(if (direct) "rtsp://192.168.1.10:554/live" else "192.168.1.10:80") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), isError = invalid)
                if (invalid) Text(stringResource(R.string.manual_invalid), color = MaterialTheme.colorScheme.error)
                FilledTonalButton(onClick = {
                    val device = if (direct) null else ManualConnection.onvif(raw)
                    val endpoint = if (direct) ManualConnection.stream(raw) else null
                    invalid = device == null && endpoint == null
                    if (!invalid) choose(device, endpoint)
                }, enabled = !busy && raw.isNotBlank(), shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.manual_next))
                }
            }
        }
    }
}

@Composable
private fun Credentials(
    model: HomeViewModel, camera: Candidate?, stream: String?, busy: Boolean, message: Int,
    operation: Operation, change: () -> Unit
) {
    val host = camera?.host ?: java.net.URI.create(requireNotNull(stream)).host
    var name by remember { mutableStateOf(host) }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var approved by remember { mutableStateOf(false) }
    var choices by remember { mutableStateOf(emptyList<StreamChoice>()) }
    var inspected by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var second by remember { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val scroll = rememberLazyListState()
    fun invalidate() {
        choices = emptyList()
        selected = null
        second = null
        inspected = false
        model.clearMessage()
    }
    val valid = ':' !in user && (user.isNotBlank() || (stream != null && password.isEmpty()))
    val ready = !busy && approved && valid
    LaunchedEffect(inspected, message) {
        if (inspected || message != 0) scroll.animateScrollToItem(1)
    }
    LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Panel {
                SectionHeading(R.drawable.ic_camera, R.string.device_credentials)
                Text(camera?.service ?: host, style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = change, enabled = !busy) { Text(stringResource(R.string.change_address)) }
                OutlinedTextField(name, { name = it.take(40) }, enabled = !busy, label = { Text(stringResource(R.string.camera_name)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(user, { user = it.take(128); invalidate(); approved = false }, enabled = !busy,
                    label = { Text(stringResource(R.string.username)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(password, { password = it.take(128); invalidate(); approved = false }, enabled = !busy,
                    label = { Text(stringResource(R.string.password)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                if (':' in user || (user.isBlank() && password.isNotEmpty())) {
                    Text(stringResource(R.string.sign_in_error), color = MaterialTheme.colorScheme.error)
                }
                Detail(R.string.local_warning)
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(approved, enabled = !busy, role = Role.Checkbox) {
                    approved = it
                    if (!it) invalidate()
                }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Checkbox(approved, onCheckedChange = null, enabled = !busy)
                    Text(stringResource(R.string.approve_camera), style = MaterialTheme.typography.bodyMedium)
                }
                if (camera != null) Button(enabled = ready, onClick = {
                    focus.clearFocus()
                    invalidate()
                    operation(R.string.setup_error) { ticket ->
                        choices = model.inspect(ticket, camera, user, password)
                        inspected = true
                    }
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) { Text(stringResource(R.string.read_profiles)) }
                else Detail(R.string.manual_note)
            }
        }
        item {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (message != 0) Text(stringResource(message), color = MaterialTheme.colorScheme.error)
            if (inspected) Text(stringResource(if (choices.isEmpty()) R.string.no_profiles else R.string.select_profile),
                style = MaterialTheme.typography.titleMedium)
        }
        items(choices, key = { "primary-" + it.token }) { choice ->
            Choice(choice.description(), selected == choice.token, !busy) { selected = choice.token; second = null }
        }
        val first = choices.singleOrNull { it.token == selected }
        val others = choices.filter { first != null && LensPair.eligible(first.token, first.source, it.token, it.source) }
        if (others.isNotEmpty()) {
            item {
                Text(stringResource(R.string.second_lens_optional), style = MaterialTheme.typography.titleMedium)
                Choice(stringResource(R.string.single_lens), second == null, !busy) { second = null }
            }
            items(others, key = { "secondary-" + it.token }) { choice ->
                Choice(choice.description(), second == choice.token, !busy) { second = choice.token }
            }
        }
        if (stream != null || selected != null) item {
            Button(enabled = ready && name.isNotBlank(), onClick = {
                focus.clearFocus()
                operation(R.string.setup_error) { ticket ->
                    val saved = if (stream != null) model.saveStream(ticket, stream, name, user, password)
                    else model.save(ticket, requireNotNull(camera), name, user, password, requireNotNull(selected), second)
                    if (saved) {
                        password = ""
                        model.savedSuccessfully(ticket)
                        model.refreshSaved(ticket)
                    } else model.report(ticket, R.string.save_error)
                }
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) { Text(stringResource(R.string.save_camera)) }
        }
    }
}

private fun StreamChoice.description(): String =
    "$label · $codec" + if (width > 0 && height > 0) " · $width × $height" else ""
