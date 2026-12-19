package myicsee.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import myicsee.app.camera.CameraSearch
import myicsee.app.camera.CameraSetupPort
import myicsee.app.camera.Candidate
import myicsee.app.camera.DiscoveryFailure
import myicsee.app.camera.isDiscoveryNetworkAvailable

/** Retain only discovery results and validated targets in the ViewModel, never passwords or approval. */
internal class DiscoveryState(
    private val scope: CoroutineScope,
    private val repository: CameraSetupPort,
    private val home: MutableStateFlow<HomeUiState>,
) {
    var result by mutableStateOf<CameraSearch?>(null)
        private set
    var candidate by mutableStateOf<Candidate?>(null)
        private set
    var stream by mutableStateOf<String?>(null)
        private set
    var running = false
        private set

    fun choose(
        device: Candidate?,
        address: String?,
    ) {
        candidate = device
        stream = address
    }

    fun checkNetwork(context: Context) {
        val handle = result?.cameras?.firstOrNull()?.networkHandle ?: return
        if (!isDiscoveryNetworkAvailable(context, handle)) {
            result = null
            if (candidate?.networkHandle == handle) choose(null, null)
            if (home.value.page == ADD) home.value = home.value.copy(message = R.string.discovery_changed)
        }
    }

    fun search() {
        if (running || home.value.busy || home.value.page != ADD) return
        running = true
        home.value = home.value.copy(busy = true, message = 0)
        scope.launch {
            var message = 0
            try {
                result = repository.discover()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: DiscoveryFailure) {
                message = failure.messageRes
                result = null
            } catch (_: Exception) {
                message = R.string.error
                result = null
            } finally {
                running = false
                home.value = home.value.copy(busy = false, message = message)
            }
        }
    }
}

internal fun validCameraLogin(
    user: String,
    password: String,
): Boolean = (user.isEmpty() && password.isEmpty()) || (user.isNotBlank() && ':' !in user)
