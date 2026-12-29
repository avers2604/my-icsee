package myicsee.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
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
    val entry = remember { ManualDraft() }
    val list = rememberLazyListState()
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

    val result = draft.result
    LaunchedEffect(entry.expanded, busy, result) {
        if (busy) {
            list.scrollToItem(0)
        } else if (entry.expanded) {
            val position = 1 + (result?.cameras?.size ?: 0)
            list.animateScrollToItem(position)
        }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        state = list,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item("search") {
            SearchPanel(result, busy, message) {
                focus.clearFocus()
                entry.expanded = false
                draft.search()
            }
        }
        if (!busy) {
            items(result?.cameras.orEmpty(), key = { it.service.ifEmpty { it.host } }) { camera ->
                FoundCamera(camera) { choose(camera, null) }
            }
            item("address") { entry.ManualEntry(::choose) }
            if (result != null) item("report") { SearchReport(result) }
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
    var loginOpen by mutableStateOf(false)
    var approved by mutableStateOf(false)
    var choices by mutableStateOf(emptyList<StreamChoice>())
    var inspected by mutableStateOf(false)
    var saving by mutableStateOf(false)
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
    val ready = !busy && approved && valid && message != R.string.camera_auth_required
    LaunchedEffect(inspected, message) {
        when {
            message == R.string.camera_auth_required -> {
                loginOpen = true
                approved = false
                scroll.animateScrollToItem(0)
            }
            inspected || message != 0 -> scroll.animateScrollToItem(1)
        }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        state = scroll,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Panel {
                Address(busy, change)
                LoginFields(busy, message == R.string.camera_auth_required)
                Approval(busy || message == R.string.camera_auth_required)
                val target = camera
                if (target != null) {
                    Button(
                        enabled = ready,
                        onClick = {
                            focus.clearFocus()
                            invalidate()
                            saving = false
                            operation(R.string.setup_error) { ticket ->
                                choices = model.setup.inspect(ticket, target, user, password)
                                inspected = true
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        shape = MaterialTheme.shapes.medium,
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
private fun SetupForm.Address(
    busy: Boolean,
    change: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Glyph(R.drawable.ic_camera, color = MaterialTheme.colorScheme.primary)
        Text(
            host,
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
        )
        IconButton(onClick = change, enabled = !busy) {
            Glyph(R.drawable.ic_edit, stringResource(R.string.change_address))
        }
    }
    Text(
        camera?.service ?: stream ?: host,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SetupForm.LoginFields(busy: Boolean, refused: Boolean) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        name,
        { name = it.take(NAME_LIMIT) },
        enabled = !busy,
        label = { Text(stringResource(R.string.camera_name)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        isError = name.isBlank(),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
    )
    if (name.isBlank()) SetupError(R.string.setup21_name_error)
    if (refused) SetupError(R.string.camera_auth_required)
    if (!loginOpen && !refused) {
        Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            onClick = { loginOpen = true },
            enabled = !busy,
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(R.drawable.ic_person, color = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.setup_login), style = MaterialTheme.typography.labelLarge)
                    Text(
                        stringResource(R.string.setup_guest),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Glyph(R.drawable.ic_plus, size = 20)
            }
        }
    } else {
        AccessFields(busy, refused)
    }
}

@Composable
private fun SetupForm.AccessFields(busy: Boolean, refused: Boolean) {
    val focus = LocalFocusManager.current
    SectionHeading(R.drawable.ic_person, R.string.device_credentials)
    if (!refused) Detail(R.string.guest_access)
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
        isError = !valid,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        shape = MaterialTheme.shapes.small,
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
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
    )
    if (!valid) SetupError(R.string.sign_in_error)
    if (user.isNotEmpty() || password.isNotEmpty()) {
        TextButton(
            enabled = !busy,
            onClick = {
                focus.clearFocus()
                user = ""
                password = ""
                approved = false
                // Keep a rejected host blocked until the user actually edits the login.
                if (!refused) {
                    if (camera != null) model.setup.credentialsChanged(host)
                    loginOpen = false
                    invalidate()
                }
            },
        ) { Text(stringResource(R.string.setup21_clear_login)) }
    }
}

@Composable
private fun SetupForm.Approval(busy: Boolean) {
    Text(
        stringResource(R.string.local_warning),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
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
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Detail(if (saving) R.string.setup21_saving else R.string.setup21_lookup)
            }
            if (message != 0 && message != R.string.camera_auth_required) SetupError(message)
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
            saving = true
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
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = MaterialTheme.shapes.medium,
    ) { Text(stringResource(R.string.save_camera)) }
}

private fun StreamChoice.description(): String =
    "$label · $codec" + if (width > 0 && height > 0) " · $width × $height" else ""
