package myicsee.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import myicsee.app.camera.Candidate
import myicsee.app.camera.ManualConnection
import myicsee.app.camera.ProfileSelection
import myicsee.app.camera.StreamChoice
import myicsee.core.HomeOperationGate
import myicsee.core.LensPair

private const val CREDENTIAL_LIMIT = 128
private const val INPUT_OVERFLOW_LIMIT = 513
private const val NAME_LIMIT = 40

internal typealias Operation = (Int, suspend (HomeOperationGate.Ticket) -> Unit) -> Unit

@Composable
internal fun SetupScreen(
    model: HomeViewModel,
    busy: Boolean,
    message: Int,
    operation: Operation,
) {
    val draft = model.discovery
    val result = draft.result
    val cameras = result?.cameras.orEmpty()
    val focus = LocalFocusManager.current

    fun choose(
        device: Candidate?,
        address: String?,
    ) {
        focus.clearFocus()
        model.clearMessage()
        draft.choose(device, address)
    }
    val target = draft.candidate
    val manual = draft.stream
    if (target != null || manual != null) {
        BackHandler(enabled = !busy) { choose(null, null) }
        if (target?.needsPort == true) {
            XmSetup(target, busy, ::choose)
            return
        }
        val form = remember(target, manual) { SetupForm(model, target, manual) }
        form.Credentials(busy, message, operation) { choose(null, null) }
        return
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Panel {
                SectionHeading(R.drawable.ic_wifi, R.string.find_lan)
                Detail(R.string.find_hint)
                Button(enabled = !busy, onClick = {
                    focus.clearFocus()
                    draft.search()
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), shape = MaterialTheme.shapes.medium) {
                    Glyph(R.drawable.ic_search, size = 20)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(if (busy) R.string.scanning else R.string.discover))
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message != 0) Text(stringResource(message), color = MaterialTheme.colorScheme.error)
                if (!busy && result != null) SearchSummary(result)
            }
        }
        items(cameras, key = { it.service.ifEmpty { it.host } }) { camera ->
            FoundCamera(camera, busy) { choose(camera, null) }
        }
        item {
            ManualEntry(busy, ::choose)
        }
    }
}

@Composable
private fun FoundCamera(
    camera: Candidate,
    busy: Boolean,
    select: () -> Unit,
) {
    Surface(onClick = select, enabled = !busy, shape = MaterialTheme.shapes.medium) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Glyph(R.drawable.ic_camera, color = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(camera.host, style = MaterialTheme.typography.titleMedium)
                Text(
                    camera.service.ifEmpty { stringResource(camera.hint()) },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Glyph(R.drawable.ic_right, stringResource(R.string.configure))
        }
    }
}

private enum class EntryMode(
    val label: String,
    val hint: Int,
    val sample: String,
) {
    ONVIF("ONVIF", R.string.manual_hint, "192.168.1.10:80"),
    RTSP("RTSP", R.string.manual_stream_hint, "rtsp://192.168.1.10:554/live"),
    X3("X3-WQ-B", R.string.x3_hint, "192.168.1.10"),
}

@Composable
private fun ManualEntry(
    busy: Boolean,
    choose: (Candidate?, String?) -> Unit,
) {
    var mode by remember { mutableStateOf(EntryMode.ONVIF) }
    var raw by remember { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    Panel {
        SectionHeading(R.drawable.ic_edit, R.string.manual_title)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (type in EntryMode.entries) {
                FilterChip(mode == type, onClick = {
                    if (type != mode) {
                        mode = type
                        invalid = false
                        raw = ""
                    }
                }, label = { Text(type.label) }, enabled = !busy)
            }
        }
        Detail(mode.hint)
        OutlinedTextField(
            raw,
            {
                raw = it.take(INPUT_OVERFLOW_LIMIT)
                invalid = false
            },
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(if (mode == EntryMode.X3) R.string.x3_ip else R.string.manual_url)) },
            enabled = !busy,
            singleLine = true,
            placeholder = { Text(mode.sample) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            isError = invalid,
        )
        if (invalid) Text(stringResource(R.string.manual_invalid), color = MaterialTheme.colorScheme.error)
        FilledTonalButton(
            onClick = {
                val device = if (mode == EntryMode.ONVIF) ManualConnection.onvif(raw) else null
                val endpoint =
                    when (mode) {
                        EntryMode.X3 -> ManualConnection.x3Stream(raw)
                        EntryMode.RTSP -> ManualConnection.stream(raw)
                        EntryMode.ONVIF -> null
                    }
                invalid = device == null && endpoint == null
                if (!invalid) choose(device, endpoint)
            },
            enabled = !busy && raw.isNotBlank(),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.manual_next))
        }
    }
}

private class SetupForm(
    val model: HomeViewModel,
    val camera: Candidate?,
    val stream: String?,
) {
    val host =
        camera?.host ?: java.net.URI
            .create(requireNotNull(stream))
            .host
    var name by mutableStateOf(host)
    var user by mutableStateOf("")
    var password by mutableStateOf("")
    var approved by mutableStateOf(false)
    var choices by mutableStateOf(emptyList<StreamChoice>())
    var inspected by mutableStateOf(false)
    var selected by mutableStateOf<String?>(null)
    var second by mutableStateOf<String?>(null)

    fun invalidate() {
        choices = emptyList()
        selected = null
        second = null
        inspected = false
        model.clearMessage()
    }

    val valid get() = validCameraLogin(user, password)

    fun offerStream(message: Int): Boolean {
        if (camera == null ||
            message == R.string.discovery_changed ||
            message == R.string.camera_auth_required
        ) {
            return false
        }
        return message != 0 || (inspected && choices.isEmpty())
    }
}

@Composable
private fun SetupForm.Credentials(
    busy: Boolean,
    message: Int,
    operation: Operation,
    change: () -> Unit,
) {
    val focus = LocalFocusManager.current
    val scroll = rememberLazyListState()
    val ready = !busy && approved && valid
    LaunchedEffect(inspected, message) {
        if (inspected || message != 0) scroll.animateScrollToItem(1)
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        state = scroll,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Panel {
                SectionHeading(R.drawable.ic_camera, R.string.device_credentials)
                Text(camera?.service ?: stream ?: host, style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = change, enabled = !busy) { Text(stringResource(R.string.change_address)) }
                Detail(R.string.guest_access)
                LoginFields(busy)
                Approval(busy)
                val target = camera
                if (target != null) {
                    Button(
                        enabled = ready,
                        onClick = {
                            focus.clearFocus()
                            invalidate()
                            operation(R.string.setup_error) { ticket ->
                                choices = model.setup.inspect(ticket, target, user, password)
                                inspected = true
                            }
                        },
                        modifier =
                            Modifier.fillMaxWidth().heightIn(
                                min = 50.dp,
                            ),
                    ) { Text(stringResource(R.string.read_profiles)) }
                } else {
                    Detail(R.string.manual_note)
                }
            }
        }
        profiles(this@Credentials, busy, message)
        if (!busy && offerStream(message)) {
            item { StreamAlternative(this@Credentials) }
        }
        if (stream != null || selected != null) {
            item { Save(ready, operation) }
        }
    }
}

@Composable
private fun StreamAlternative(form: SetupForm) {
    val stream = ManualConnection.x3Stream(form.host) ?: return
    Detail(R.string.direct_stream_note)
    TextButton(onClick = {
        form.password = ""
        form.model.clearMessage()
        form.model.discovery.choose(null, stream)
    }) { Text(stringResource(R.string.direct_stream_open)) }
}

@Composable
private fun SetupForm.LoginFields(busy: Boolean) {
    OutlinedTextField(
        name,
        { name = it.take(NAME_LIMIT) },
        enabled = !busy,
        label = { Text(stringResource(R.string.camera_name)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        user,
        {
            val value = it.take(CREDENTIAL_LIMIT)
            if (value != user && camera != null) model.setup.credentialsChanged(host)
            user = value
            invalidate()
            approved = false
        },
        enabled = !busy,
        label = { Text(stringResource(R.string.username)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        password,
        {
            val value = it.take(CREDENTIAL_LIMIT)
            if (value != password && camera != null) model.setup.credentialsChanged(host)
            password = value
            invalidate()
            approved = false
        },
        enabled = !busy,
        label = { Text(stringResource(R.string.password)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
    if (!valid) {
        Text(stringResource(R.string.sign_in_error), color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun SetupForm.Approval(busy: Boolean) {
    Detail(R.string.local_warning)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(
                min = 48.dp,
            ).toggleable(approved, enabled = !busy, role = Role.Checkbox) {
                approved = it
                if (!it) invalidate()
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(approved, onCheckedChange = null, enabled = !busy)
        Text(stringResource(R.string.approve_camera), style = MaterialTheme.typography.bodyMedium)
    }
}

private fun LazyListScope.profiles(
    form: SetupForm,
    busy: Boolean,
    message: Int,
) {
    with(form) {
        item {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (message != 0) Text(stringResource(message), color = MaterialTheme.colorScheme.error)
            if (inspected) {
                Text(
                    stringResource(if (choices.isEmpty()) R.string.no_profiles else R.string.select_profile),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
        items(choices, key = { "primary-" + it.token }) { choice ->
            Choice(choice.description(), selected == choice.token, !busy) {
                selected = choice.token
                second = null
            }
        }
        val first = choices.singleOrNull { it.token == selected }
        val others =
            choices.filter {
                first != null &&
                    LensPair.eligible(
                        first.token,
                        first.source,
                        it.token,
                        it.source,
                    )
            }
        if (others.isNotEmpty()) {
            item {
                Text(stringResource(R.string.second_lens_optional), style = MaterialTheme.typography.titleMedium)
                Choice(stringResource(R.string.single_lens), second == null, !busy) { second = null }
            }
            items(others, key = { "secondary-" + it.token }) { choice ->
                Choice(choice.description(), second == choice.token, !busy) { second = choice.token }
            }
        }
    }
}

@Composable
private fun SetupForm.Save(
    ready: Boolean,
    operation: Operation,
) {
    val focus = LocalFocusManager.current
    Button(
        enabled = ready && name.isNotBlank(),
        onClick = {
            focus.clearFocus()
            operation(R.string.setup_error) { ticket ->
                val saved =
                    if (stream != null) {
                        model.setup.saveStream(ticket, stream, name, user, password)
                    } else {
                        model.setup.save(
                            ticket,
                            requireNotNull(camera),
                            CameraLoginData(name, user, password),
                            ProfileSelection(requireNotNull(selected), second),
                        )
                    }
                if (saved) {
                    password = ""
                    model.savedSuccessfully(ticket)
                    model.setup.refreshSaved(ticket)
                } else {
                    model.report(ticket, R.string.save_error)
                }
            }
        },
        modifier =
            Modifier.fillMaxWidth().heightIn(
                min = 50.dp,
            ),
    ) { Text(stringResource(R.string.save_camera)) }
}

private fun StreamChoice.description(): String =
    "$label · $codec" + if (width > 0 && height > 0) " · $width × $height" else ""
