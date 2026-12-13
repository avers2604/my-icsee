package myicsee.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import myicsee.core.DiscoveredCamera

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val discovery = OnvifDiscovery(applicationContext)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                DiscoveryScreen(discovery)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiscoveryScreen(discovery: OnvifDiscovery) {
    val scope = rememberCoroutineScope()
    var cameras by remember { mutableStateOf(emptyList<DiscoveredCamera>()) }
    var scanning by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.app_name)) }) }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(stringResource(R.string.intro), style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(12.dp))
                Button(enabled = !scanning, onClick = {
                    scanning = true
                    failed = false
                    cameras = emptyList()
                    scope.launch {
                        try { cameras = discovery.scan() }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { failed = true }
                        finally { scanning = false; searched = true }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.discover)) }
                if (scanning) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.scanning))
                } else if (failed) Text(stringResource(R.string.error))
                else if (searched && cameras.isEmpty()) Text(stringResource(R.string.empty))
                else if (cameras.isNotEmpty()) Text(stringResource(R.string.found))
            }
            items(cameras, key = { it.serviceUrl }) { camera ->
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(camera.address, style = MaterialTheme.typography.titleMedium)
                        Text(camera.serviceUrl, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item { Text(stringResource(R.string.not_ready), style = MaterialTheme.typography.bodySmall) }
        }
    }
}
