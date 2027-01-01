package myicsee.app

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myicsee.app.camera.SdkEntry
import myicsee.app.camera.CameraVault
import myicsee.app.camera.CloudLink
import myicsee.app.camera.CloudProvider
import myicsee.app.camera.CloudQr
import myicsee.app.camera.CloudRouter
import myicsee.app.camera.RemoteReadiness
import myicsee.app.camera.CameraReachability
import myicsee.app.camera.HomeVpn
import myicsee.core.AppearanceSettings

private const val SERIAL_LENGTH = 16
private const val CHANNEL_LENGTH = 2

// No serial, image URI or credentials in the intent, saved state or analytics.
internal class CloudSettingsActivity : ComponentActivity() {
    private var openingSdk = false

    override fun onResume() {
        super.onResume()
        openingSdk = false
    }

    private val vault by lazy { CameraVault(this) }
    private val camera by lazy { vault.read(intent.getStringExtra(CloudRouter.ID)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        enableEdgeToEdge()
        val appearance = AppearanceStore(applicationContext)
        setContent {
            val read by appearance.state.collectAsStateWithLifecycle(initialValue = AppearanceRead.Loading)
            val settings = (read as? AppearanceRead.Ready)?.settings ?: AppearanceSettings()
            MyICSeeTheme(settings.theme.dark(isSystemInDarkTheme())) {
                Surface(Modifier.fillMaxSize()) { EditLink() }
            }
        }
    }

    private class Form {
        var serial by mutableStateOf("")
        var channel by mutableStateOf("1")
        var auto by mutableStateOf(false)
        var saved by mutableStateOf(false)
        var show by mutableStateOf(false)
        var busy by mutableStateOf(true)
        var error by mutableStateOf<Int?>(null)
        var title by mutableStateOf("")
        var vpn by mutableStateOf(false)

        fun replace(input: String) {
            serial = input
            auto = false
            error = null
        }
    }

    private suspend fun Form.load() {
        val profile = withContext(Dispatchers.IO) { camera }
        if (profile == null) {
            finish()
            return
        }
        title = profile.name
        vpn = HomeVpn.selected(this@CloudSettingsActivity, profile.id)
        val link = withContext(Dispatchers.IO) { vault.cloud.find(profile) }
        saved = link != null
        serial = link?.serial.orEmpty()
        channel = ((link?.channel ?: 0) + 1).toString()
        auto = link?.auto == true && CloudProvider.AVAILABLE && !vpn
        busy = false
    }

    private suspend fun Form.applyChange(remove: Boolean) {
        if (busy || isFinishing) return
        val profile = camera ?: return
        val link = CloudLink.create(serial, (channel.toIntOrNull() ?: 0) - 1, auto)
        if (link == null && !remove) {
            error = R.string.cloud_invalid
            return
        }
        busy = true
        val ok =
            withContext(Dispatchers.IO) {
                vault.cloud.update(profile.id, profile.host(), if (remove) null else link)
            }
        if (ok) finish() else error = R.string.cloud_save_failed
        busy = false
    }

    private suspend fun Form.testSaved() {
        if (busy || openingSdk || isFinishing || !CloudProvider.AVAILABLE) return
        busy = true
        try {
            val profile = camera ?: return
            val entered = CloudLink.create(serial, (channel.toIntOrNull() ?: 0) - 1, auto)
            val check = withContext(Dispatchers.IO) {
                val host = this@CloudSettingsActivity
                RemoteReadiness.evaluate(CloudProvider.AVAILABLE, HomeVpn.selected(host, profile.id),
                    vault.cloud.find(profile), entered, CameraReachability.network(host, profile) != null,
                    CloudRouter.online(host))
            }
            if (isFinishing || isDestroyed || !hasWindowFocus()) return
            error = check.text.takeUnless { check == RemoteReadiness.READY }
            // The remote activity must independently recheck the binding, route and denied-login lock.
            if (check == RemoteReadiness.READY) {
                openingSdk = true
                SdkEntry.open(this@CloudSettingsActivity, profile.id, remote = true)
            }
        } finally {
            busy = false
        }
    }

    @Composable
    private fun EditLink() {
        val form = remember { Form() }
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) { form.load() }
        Column(
            Modifier
                .safeDrawingPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            TextButton(onClick = { finish() }) { Text(stringResource(R.string.cloud_close)) }
            Text(stringResource(if (DIRECT_XM_CARD) R.string.xm25_serial else R.string.cloud_title), style = MaterialTheme.typography.headlineSmall)
            Text(form.title, color = MaterialTheme.colorScheme.primary)
            if (SdkEntry.enabled && CloudProvider.AVAILABLE) {
                Text(stringResource(R.string.sdk24_direct_note))
                Button(
                    onClick = {
                        if (!openingSdk && !isFinishing && !form.busy && !form.vpn) {
                            camera?.let {
                                openingSdk = true
                                SdkEntry.open(this@CloudSettingsActivity, it.id)
                            }
                        }
                    },
                    enabled = !form.busy && !form.vpn,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.sdk24_local)) }
                if (form.vpn) Text(stringResource(R.string.sdk24_route))
                Text(stringResource(R.string.sdk24_remote), style = MaterialTheme.typography.titleMedium)
            }
            if (DIRECT_XM_CARD && !form.saved) {
                if (!form.busy) Text(stringResource(R.string.cloud_disabled))
                return@Column
            }
            Text(stringResource(R.string.cloud_help))
            form.SerialField()
            form.ChannelField()
            form.Access()
            form.error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = { scope.launch { form.applyChange(false) } },
                enabled = !form.busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.cloud_save)) }
            if (form.saved && CloudProvider.AVAILABLE) {
                OutlinedButton(onClick = { scope.launch { form.testSaved() } },
                    enabled = !form.busy && !form.vpn && form.auto,
                    modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.p2p29_open)) }
            }
            if (form.saved) {
                TextButton(onClick = { scope.launch { form.applyChange(true) } }, enabled = !form.busy) {
                    Text(stringResource(R.string.cloud_remove), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    @Composable
    private fun Form.SerialField() {
        val scope = rememberCoroutineScope()
        val picker =
            rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                if (uri != null) {
                    busy = true
                    scope.launch {
                        val sn = withContext(Dispatchers.IO) { CloudQr.read(contentResolver, uri) }
                        if (sn == null) error = R.string.cloud_qr_failed else replace(sn)
                        busy = false
                    }
                }
            }
        OutlinedTextField(
            value = serial,
            onValueChange = { if (it.trim().length <= SERIAL_LENGTH) replace(it.trim()) },
            enabled = !busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            visualTransformation =
                if (show) {
                    androidx.compose.ui.text.input.VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
            label = { Text(stringResource(R.string.cloud_serial)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        TextButton(onClick = { show = !show }, enabled = !busy) {
            Text(stringResource(if (show) R.string.cloud_hide else R.string.cloud_reveal))
        }
        OutlinedButton(onClick = {
            runCatching { picker.launch("image/*") }.onFailure { error = R.string.cloud_qr_failed }
        }, enabled = !busy) { Text(stringResource(R.string.cloud_pick)) }
    }

    @Composable
    private fun Form.ChannelField() {
        OutlinedTextField(
            value = channel,
            onValueChange = { if (it.length <= CHANNEL_LENGTH && it.all(Char::isDigit)) channel = it },
            enabled = !busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            label = { Text(stringResource(R.string.cloud_channel)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    @Composable
    private fun Form.Access() {
        val explanation =
            when {
                !CloudProvider.AVAILABLE -> R.string.cloud_disabled
                vpn -> R.string.cloud_pinned
                else -> R.string.cloud_consent
            }
        Text(stringResource(explanation), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (explanation == R.string.cloud_consent) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.cloud_auto), Modifier.weight(1f))
                Switch(checked = auto, onCheckedChange = { auto = it }, enabled = !busy)
            }
        }
    }
}
