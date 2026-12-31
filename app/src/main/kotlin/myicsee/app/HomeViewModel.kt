package myicsee.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import myicsee.app.camera.CameraSetupPort
import myicsee.app.camera.CameraSetupRepository
import myicsee.app.camera.Candidate
import myicsee.app.camera.HomeLenses
import myicsee.app.camera.ProfileSelection
import myicsee.app.camera.SavedCamera
import myicsee.app.camera.StreamChoice
import myicsee.core.HomeOperationGate

private const val QUERY_LIMIT = 80

/** Session-only UI state. No credentials, bitmaps, camera objects or SavedStateHandle. */
internal data class HomeUiState(
    val saved: List<SavedCamera> = emptyList(),
    val busy: Boolean = false,
    val page: Int = 0,
    val filter: String = "",
    val message: Int = 0,
)

/** All state/operation gate calls are confined to the Activity main thread. */
internal class HomeViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val repository: CameraSetupPort = CameraSetupRepository(application)
    private val gate = HomeOperationGate()
    private val mutableState = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = mutableState.asStateFlow()

    var listIndex = 0
    var listOffset = 0
    private val pinned = application.getSharedPreferences("camera_order", 0)
    // Start the preference load above, but never block Activity creation waiting for the pin.
    // The first nonempty list reads it after the vault and lens preferences have been restored.
    private val pin by lazy(LazyThreadSafetyMode.NONE) {
        androidx.compose.runtime.mutableStateOf(pinned.getString("first", null))
    }
    val firstCamera get() = pin.value

    fun pinFirst(id: String?) {
        pin.value = id
        pinned.edit().putString("first", id).apply()
    }

    private val lensPrefs = HomeLenses(application)
    private val choices = androidx.compose.runtime.mutableStateMapOf<String, Int>()
    val lenses: Map<String, Int> get() = choices

    fun chooseLens(record: SavedCamera, lens: Int) {
        if (record !in mutableState.value.saved || !record.dualLens || lens !in 0..1) return
        lensPrefs.remember(record, lens)
        if (lens == 1) choices[record.id] = 1 else choices.remove(record.id)
    }

    private fun restoreLenses(records: List<SavedCamera>) {
        refusals.retain(records)
        val restored = lensPrefs.restore(records)
        if (choices != restored) {
            choices.keys.toList().filterNot(restored::containsKey).forEach { choices.remove(it) }
            choices.putAll(restored)
        }
    }

    val refusals = myicsee.app.camera.HomeRefusals.session
    val discovery = DiscoveryState(viewModelScope, repository, mutableState)

    fun startSession() {
        repository.resume()
        gate.start()
        discovery.checkNetwork(getApplication())
    }

    fun stopSession() {
        gate.stop()
        mutableState.value = mutableState.value.copy(busy = discovery.running)
        repository.pause()
    }

    fun navigate(page: Int) {
        if (gate.isRunning() && !mutableState.value.busy && page in 0..EVENTS) {
            if (page != ADD) discovery.choose(null, null)
            mutableState.value = mutableState.value.copy(page = page, message = 0)
        }
    }

    fun search(query: String) {
        if (gate.isRunning()) mutableState.value = mutableState.value.copy(filter = query.take(QUERY_LIMIT))
    }

    fun clearMessage() {
        if (gate.isRunning() && !mutableState.value.busy) mutableState.value = mutableState.value.copy(message = 0)
    }

    fun beginOperation(): HomeOperationGate.Ticket? {
        if (mutableState.value.busy) return null
        val ticket = gate.begin() ?: return null
        mutableState.value = mutableState.value.copy(busy = true, message = 0)
        return ticket
    }

    fun finishOperation(ticket: HomeOperationGate.Ticket) {
        if (gate.finish(ticket)) mutableState.value = mutableState.value.copy(busy = false)
    }

    fun report(
        ticket: HomeOperationGate.Ticket,
        message: Int,
    ) {
        if (gate.accepts(ticket)) mutableState.value = mutableState.value.copy(message = message)
    }

    fun savedSuccessfully(ticket: HomeOperationGate.Ticket) {
        if (gate.accepts(ticket)) {
            discovery.choose(null, null)
            mutableState.value =
                mutableState.value.copy(page = 0, filter = "", message = R.string.saved_ok)
        }
    }

    val setup = SetupOperations(gate, repository, mutableState, ::restoreLenses)

    override fun onCleared() {
        stopSession()
        super.onCleared()
    }
}

internal class SetupOperations(
    private val gate: HomeOperationGate,
    private val repository: CameraSetupPort,
    private val mutableState: MutableStateFlow<HomeUiState>,
    private val restoreLenses: (List<SavedCamera>) -> Unit,
) {
    fun credentialsChanged(host: String) = repository.credentialsChanged(host)

    suspend fun refreshSaved(ticket: HomeOperationGate.Ticket) {
        ensureCurrent(ticket)
        val records = repository.saved()
        ensureCurrent(ticket)
        restoreLenses(records)
        mutableState.value = mutableState.value.copy(saved = records.toList())
    }

    suspend fun rename(
        ticket: HomeOperationGate.Ticket,
        id: String,
        name: String,
    ): Boolean {
        ensureCurrent(ticket)
        val result = repository.rename(id, name)
        ensureCurrent(ticket)
        return result
    }

    suspend fun delete(
        ticket: HomeOperationGate.Ticket,
        id: String,
    ): Boolean {
        ensureCurrent(ticket)
        val result = repository.delete(id)
        ensureCurrent(ticket)
        return result
    }

    suspend fun ensureCurrent(ticket: HomeOperationGate.Ticket) {
        currentCoroutineContext().ensureActive()
        if (!gate.accepts(ticket)) throw CancellationException("Home session ended")
    }

    suspend fun inspect(
        ticket: HomeOperationGate.Ticket,
        candidate: Candidate,
        user: String,
        password: String,
    ): List<StreamChoice> {
        ensureCurrent(ticket)
        val result = repository.inspect(candidate, user, password)
        ensureCurrent(ticket)
        return result
    }

    suspend fun save(
        ticket: HomeOperationGate.Ticket,
        candidate: Candidate,
        login: CameraLoginData,
        selection: ProfileSelection,
    ): Boolean {
        ensureCurrent(ticket)
        val result = repository.save(candidate, login.name, login.user, login.password, selection)
        ensureCurrent(ticket)
        return result
    }

    suspend fun saveStream(
        ticket: HomeOperationGate.Ticket,
        address: String,
        name: String,
        user: String,
        password: String,
    ): Boolean {
        ensureCurrent(ticket)
        val result = repository.saveStream(address, name, user, password)
        ensureCurrent(ticket)
        return result
    }
}

internal class CameraLoginData(
    val name: String,
    val user: String,
    val password: String,
)
