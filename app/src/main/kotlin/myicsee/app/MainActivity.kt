package myicsee.app

import android.os.Bundle
import android.content.Intent
import androidx.compose.ui.platform.LocalContext
import myicsee.app.camera.CameraPreviewActivity
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import myicsee.app.camera.CameraSetupRepository
import myicsee.app.camera.Candidate
import myicsee.app.camera.SavedCamera
import myicsee.app.camera.StreamChoice
import myicsee.core.LensPair

class MainActivity : ComponentActivity() {
    private lateinit var repository: CameraSetupRepository
    private var foreground by mutableStateOf(false)
    private var epoch by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        repository = CameraSetupRepository(applicationContext)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                if (foreground) key(epoch) { CameraScreen(repository) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        repository.resume()
        epoch++
        foreground = true
    }

    override fun onStop() {
        foreground = false
        repository.pause()
        super.onStop()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CameraScreen(repository: CameraSetupRepository) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var saved by remember { mutableStateOf(emptyList<SavedCamera>()) }
    var cameras by remember { mutableStateOf(emptyList<Candidate>()) }
    var candidate by remember { mutableStateOf<Candidate?>(null) }
    var name by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var choices by remember { mutableStateOf(emptyList<StreamChoice>()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var second by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var inspected by remember { mutableStateOf(false) }
    var approved by remember { mutableStateOf(false) }
    var message by remember { mutableIntStateOf(0) }
    var remove by remember { mutableStateOf<SavedCamera?>(null) }

    fun clearSetup() {
        candidate = null
        name = ""
        user = ""
        password = ""
        choices = emptyList()
        selected = null
        second = null
        inspected = false
        approved = false
    }

    fun invalidateInspection() {
        choices = emptyList()
        selected = null
        second = null
        inspected = false
    }

    fun operation(error: Int = R.string.setup_error, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = 0
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = error }
            finally { busy = false }
        }
    }

    LaunchedEffect(Unit) { saved = repository.saved() }
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.app_name)) }) }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(stringResource(R.string.saved_cameras), style = MaterialTheme.typography.titleLarge)
                if (saved.isEmpty()) Text(stringResource(R.string.no_saved))
            }
            items(saved, key = { "saved-" + it.id }) { record ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(record.name ?: stringResource(R.string.unreadable), style = MaterialTheme.typography.titleMedium)
                        record.host?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        if (record.dualLens) Text(stringResource(R.string.dual_lens), style = MaterialTheme.typography.bodySmall)
                        Button(enabled = !busy && candidate == null && record.name != null, onClick = {
                            context.startActivity(Intent(context, CameraPreviewActivity::class.java).putExtra(CameraPreviewActivity.EXTRA_ID, record.id))
                        }) { Text(stringResource(R.string.camera_preview)) }
                        TextButton(enabled = !busy, onClick = { remove = record }) { Text(stringResource(R.string.remove)) }
                    }
                }
            }
            item {
                HorizontalDivider()
                Text(stringResource(R.string.intro), style = MaterialTheme.typography.bodyLarge)
                Button(enabled = !busy && candidate == null, onClick = {
                    searched = false
                    cameras = emptyList()
                    operation(R.string.error) {
                        cameras = repository.discover()
                        searched = true
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.discover)) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message != 0) Text(stringResource(message), color = MaterialTheme.colorScheme.onSurface)
                if (searched && cameras.isEmpty()) Text(stringResource(R.string.empty))
                else if (cameras.isNotEmpty()) Text(stringResource(R.string.found))
            }
            items(cameras, key = { "found-" + it.host }) { camera ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(camera.host, style = MaterialTheme.typography.titleMedium)
                        Text(camera.service, style = MaterialTheme.typography.bodySmall)
                        Button(enabled = !busy && candidate == null, onClick = {
                            clearSetup()
                            candidate = camera
                            name = camera.host
                            message = 0
                        }) { Text(stringResource(R.string.configure)) }
                    }
                }
            }
            candidate?.let { camera ->
                item(key = "setup") {
                    Text(stringResource(R.string.configure) + " · " + camera.host, style = MaterialTheme.typography.titleLarge)
                    OutlinedTextField(name, { name = it.take(40) }, enabled = !busy,
                        label = { Text(stringResource(R.string.camera_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(user, { user = it.take(128); invalidateInspection(); approved = false }, enabled = !busy,
                        label = { Text(stringResource(R.string.username)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(password, { password = it.take(128); invalidateInspection(); approved = false }, enabled = !busy,
                        label = { Text(stringResource(R.string.password)) }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.local_warning), style = MaterialTheme.typography.bodySmall)
                    Row {
                        Checkbox(checked = approved, onCheckedChange = { approved = it; if (!it) invalidateInspection() }, enabled = !busy)
                        Text(stringResource(R.string.approve_camera), modifier = Modifier.padding(top = 12.dp))
                    }
                    Button(enabled = !busy && approved && user.isNotBlank(), onClick = {
                        invalidateInspection()
                        operation {
                            choices = repository.inspect(camera, user, password)
                            inspected = true
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.read_profiles)) }
                    if (inspected && choices.isEmpty()) Text(stringResource(R.string.no_profiles))
                    if (choices.isNotEmpty()) Text(stringResource(R.string.select_profile), style = MaterialTheme.typography.titleMedium)
                }
                items(choices, key = { "stream-" + it.token }) { choice ->
                    Row {
                        RadioButton(selected = selected == choice.token, onClick = { selected = choice.token; second = null }, enabled = !busy)
                        Column(Modifier.padding(top = 8.dp)) {
                            Text(choice.label)
                            Text(choice.codec + if (choice.width > 0 && choice.height > 0) " · " + choice.width + " × " + choice.height else "",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                val first = choices.singleOrNull { it.token == selected }
                val secondaryChoices = choices.filter { other -> first != null && LensPair.eligible(first.token, first.source, other.token, other.source) }
                if (secondaryChoices.isNotEmpty()) {
                    item(key = "secondary-header") {
                        Text(stringResource(R.string.second_lens_optional), style = MaterialTheme.typography.titleMedium)
                        Row {
                            RadioButton(selected = second == null, onClick = { second = null }, enabled = !busy)
                            Text(stringResource(R.string.single_lens), modifier = Modifier.padding(top = 12.dp))
                        }
                    }
                    items(secondaryChoices, key = { "second-" + it.token }) { choice ->
                        Row {
                            RadioButton(selected = second == choice.token, onClick = { second = choice.token }, enabled = !busy)
                            Text(choice.label + " · " + choice.codec + " · " + choice.width + " × " + choice.height, modifier = Modifier.padding(top = 12.dp))
                        }
                    }
                }
                item(key = "save") {
                    Button(enabled = !busy && approved && selected != null && name.isNotBlank(), onClick = {
                        val token = selected ?: return@Button
                        operation {
                            if (repository.save(camera, name, user, password, token, second)) {
                                clearSetup()
                                saved = repository.saved()
                                message = R.string.saved_ok
                            } else message = R.string.save_error
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.save_camera)) }
                    TextButton(enabled = !busy, onClick = { clearSetup(); message = 0 }) { Text(stringResource(R.string.cancel)) }
                }
            }
            item { Text(stringResource(R.string.not_ready), style = MaterialTheme.typography.bodySmall) }
        }
    }
    remove?.let { record ->
        AlertDialog(onDismissRequest = { remove = null },
            title = { Text(stringResource(R.string.remove)) },
            text = { Text(stringResource(R.string.remove_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    remove = null
                    operation {
                        if (repository.delete(record.id)) saved = repository.saved()
                        else message = R.string.save_error
                    }
                }) { Text(stringResource(R.string.remove)) }
            },
            dismissButton = { TextButton(onClick = { remove = null }) { Text(stringResource(R.string.cancel)) } })
    }
}
