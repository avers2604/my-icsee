package myicsee.app

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myicsee.app.camera.CameraAccessDenied
import myicsee.app.camera.CameraCommand
import myicsee.app.camera.CameraPreviewActivity
import myicsee.app.camera.CameraProfile
import myicsee.app.camera.CameraShortcut
import myicsee.app.camera.CloudRouter
import myicsee.app.camera.DiscoveryFailure
import myicsee.app.camera.HevcDiagnosticActivity
import myicsee.app.camera.HomeBoard
import myicsee.app.camera.HomeVpn
import myicsee.app.camera.OnvifFailure
import myicsee.app.camera.SavedCamera
import myicsee.app.camera.SdkEntry
import myicsee.app.camera.TrackingSheet
import myicsee.app.camera.homeHeights
import myicsee.app.camera.homeRowKey
import myicsee.app.camera.trackingProfile
import myicsee.core.AppearanceSettings
import myicsee.core.HomeOperationGate
import myicsee.core.HomePolicy
import myicsee.core.HomeTheme
import java.io.IOException

private const val CAMERA_NAME_LIMIT = 40

class MainActivity : ComponentActivity() {
    private var trackingSheet: TrackingSheet? = null

    internal fun tracking(
        id: String,
        dark: Boolean,
    ) {
        if (!previewAllowed || isFinishing) return
        val ticket = model.beginOperation() ?: return
        val epochAtClick = previewEpoch
        lifecycleScope.launch {
            try {
                val profile = withContext(Dispatchers.IO) { trackingProfile(this@MainActivity, id) }
                if (!acceptsPreview(epochAtClick) || isFinishing) return@launch
                if (profile == null) {
                    model.report(ticket, R.string.setup_error)
                    return@launch
                }
                trackingSheet?.close()
                trackingSheet = TrackingSheet(this@MainActivity, profile, dark).also { it.show() }
            } finally {
                model.finishOperation(ticket)
            }
        }
    }

    private var offered = false
    private var lanNotice: android.app.AlertDialog? = null
    private fun hasLanPermission() = myicsee.app.camera.localAccessGranted(this)

    private val lanPermission = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed && hasLanPermission()) {
            previewAllowed = true
            previewEpoch++
        } else offerLanPermission()
    }

    private fun offerLanPermission() {
        if (isFinishing || isDestroyed || lanNotice?.isShowing == true) return
        lanNotice = android.app.AlertDialog.Builder(this).setTitle(R.string.lan_title)
            .setMessage(R.string.lan_needed)
            .setPositiveButton(if (offered) R.string.lan_settings else R.string.lan_allow) { _, _ ->
                if (!offered) {
                    offered = true
                    lanPermission.launch(myicsee.app.camera.LOCAL_ACCESS)
                } else {
                    startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.fromParts("package", packageName, null)))
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private lateinit var model: HomeViewModel
    internal val board by lazy(LazyThreadSafetyMode.NONE) { HomeBoard(this, model.refusals) }
    private var foreground by mutableStateOf(false)
    private var epoch by mutableIntStateOf(0)
    private lateinit var appearance: AppearanceStore
    private var settingsSaving by mutableStateOf(false)
    private var settingsWriteError by mutableStateOf(false)
    private var previewAllowed by mutableStateOf(false)
    private var previewEpoch by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        appearance = AppearanceStore(applicationContext)
        enableEdgeToEdge()
        model = ViewModelProvider(this)[HomeViewModel::class.java]
        setContent {
            val read by appearance.state.collectAsStateWithLifecycle(initialValue = AppearanceRead.Loading)
            val settings = (read as? AppearanceRead.Ready)?.settings ?: AppearanceSettings()
            val dark = settings.theme.dark(isSystemInDarkTheme())
            LaunchedEffect(dark) {
                val style =
                    if (dark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            MyICSeeTheme(dark) {
                if (foreground) {
                    key(epoch) {
                        CameraScreen(
                            model,
                            this@MainActivity,
                            previewAllowed,
                            previewEpoch,
                            HomeOptions(
                                settings.theme,
                                read is AppearanceRead.Ready && !settingsSaving,
                                read is AppearanceRead.Failed || settingsWriteError,
                                onTheme = { next -> saveAppearance { appearance.setTheme(next) } },
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun saveAppearance(write: suspend () -> Unit) {
        if (settingsSaving) return
        settingsSaving = true
        settingsWriteError = false
        lifecycleScope.launch {
            try {
                write()
            } catch (
                e: CancellationException,
            ) {
                throw e
            } catch (_: IOException) {
                settingsWriteError = true
            } finally {
                settingsSaving = false
            }
        }
    }

    override fun onStart() {
        super.onStart()
        model.startSession()
        epoch++
        foreground = true
    }

    internal fun previewEnabled() = previewAllowed

    internal fun acceptsPreview(epoch: Int) = previewAllowed && previewEpoch == epoch

    private var openingCardScreen = false

    // A second touch can reach the player under a closing popup before Android delivers onPause.
    internal fun openCardScreen(start: () -> Unit) {
        if (openingCardScreen || !previewAllowed || !foreground || isFinishing || isDestroyed) return
        openingCardScreen = true
        try {
            start()
        } catch (error: RuntimeException) {
            openingCardScreen = false
            if (error !is android.content.ActivityNotFoundException && error !is SecurityException) throw error
            android.widget.Toast.makeText(this, R.string.setup_error, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        board.stop()
    }

    override fun onResume() {
        super.onResume()
        openingCardScreen = false
        previewAllowed = hasLanPermission()
        if (!previewAllowed) offerLanPermission() else lanNotice?.dismiss()
    }

    override fun onPause() {
        trackingSheet?.close()
        trackingSheet = null
        previewAllowed = false
        board.stop()
        previewEpoch++
        super.onPause()
    }

    override fun onStop() {
        foreground = false
        model.stopSession()
        super.onStop()
    }
}

internal class HomeOptions(
    val theme: HomeTheme,
    val settingsEnabled: Boolean,
    val settingsError: Boolean,
    val onTheme: (HomeTheme) -> Unit,
)

private class CameraEdits {
    var route by mutableStateOf<SavedCamera?>(null)
    var rename by mutableStateOf<SavedCamera?>(null)
    var showSearch by mutableStateOf(false)
    var reload by mutableIntStateOf(0)
    var refreshing by mutableStateOf(true)
    var remove by mutableStateOf<SavedCamera?>(null)
}

private class PageSession(
    val scope: CoroutineScope,
    val edits: CameraEdits,
)

private class CameraPage(
    val model: HomeViewModel,
    val host: MainActivity,
    val session: PageSession,
    val home: HomeUiState,
    val listState: LazyListState,
) {
    val scope get() = session.scope
    val edits = session.edits
    val saved get() = home.saved
    val busy get() = home.busy
    val message get() = home.message
    val page get() = home.page
    val filter get() = home.filter
    val hasSpace get() = saved.size < CameraProfile.LIMIT
    val lenses get() = model.lenses
    var rename by edits::rename
    var remove by edits::remove
    var showSearch by edits::showSearch
    var reload by edits::reload
    val blocked get() = busy || remove != null || rename != null

    fun operation(
        error: Int = R.string.setup_error,
        block: suspend (HomeOperationGate.Ticket) -> Unit,
    ) {
        val ticket = model.beginOperation() ?: return
        // UNDISPATCHED enters try/finally even if this composition is canceled immediately.
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                block(ticket)
            } catch (
                e: CancellationException,
            ) {
                throw e
            } catch (_: CameraAccessDenied) {
                model.report(ticket, R.string.camera_auth_required)
            } catch (failure: OnvifFailure) {
                model.report(ticket, failure.messageRes)
            } catch (failure: DiscoveryFailure) {
                model.report(ticket, failure.messageRes)
            } catch (_: Exception) {
                model.report(ticket, error)
            } finally {
                model.finishOperation(ticket)
            }
        }
    }

    fun navigate(next: Int) {
        if (next == page || busy) return
        val setup = model.discovery
        val editing = setup.candidate != null || setup.stream != null
        if (page == ADD && next == CAMERAS && editing) {
            setup.choose(null, null)
            model.clearMessage()
            return
        }
        host.board.stop()
        model.search("")
        showSearch = false
        model.navigate(next)
    }

    fun searchToggle() {
        if (showSearch) model.search("")
        showSearch = !showSearch
    }
}

@Composable
private fun CameraScreen(
    model: HomeViewModel,
    host: MainActivity,
    previewAllowed: Boolean,
    previewEpoch: Int,
    options: HomeOptions,
) {
    val scope = rememberCoroutineScope()
    val home by model.state.collectAsStateWithLifecycle()
    val edits = remember { CameraEdits().apply { showSearch = home.filter.isNotEmpty() } }
    val listState = rememberLazyListState(model.listIndex, model.listOffset)
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) ->
                if (model.state.value.page == CAMERAS && model.state.value.filter.isBlank()) {
                    model.listIndex = index
                    model.listOffset = offset
                }
            }
    }
    val screen = remember(model, host, scope, edits, home, listState) {
        CameraPage(model, host, PageSession(scope, edits), home, listState)
    }
    with(screen) {
        LaunchedEffect(Unit) {
            // Do not open a stale saved list for a frame before the initial vault refresh.
            if (page != ADD && !busy) {
                operation { ticket ->
                    try {
                        model.setup.refreshSaved(ticket)
                    } finally {
                        edits.refreshing = false
                    }
                }
            } else {
                edits.refreshing = false
            }
        }
        Layout(options, previewAllowed, previewEpoch)
        CameraDialogs()
    }
}

@Composable
private fun CameraPage.Layout(
    options: HomeOptions,
    previewAllowed: Boolean,
    previewEpoch: Int,
) {
    BackHandler(enabled = page != CAMERAS || showSearch) {
        if (!busy) {
            if (showSearch) searchToggle() else navigate(CAMERAS)
        }
    }
    Scaffold(
        bottomBar = { if (page != ADD) HomeBar(page, !busy, ::navigate) },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
                HomeHeader(
                    page,
                    !busy,
                    hasSpace && saved.isNotEmpty(),
                    saved.isNotEmpty(),
                    HeaderActions(::navigate, ::searchToggle, saved.size) { reload++ },
                )
                when (page) {
                    EVENTS -> EventScreen(saved, reload) { navigate(CAMERAS) }
                    ADD -> SetupScreen(model, busy, message, ::operation)
                    SETTINGS ->
                        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
                            item {
                                SettingsPanels(options)
                            }
                        }
                    CAMERAS -> CameraList(previewAllowed, previewEpoch)
                }
            }
        }
    }
}

@Composable
private fun CameraPage.CameraList(
    previewAllowed: Boolean,
    previewEpoch: Int,
) {
    // Avoid composing a temporary empty-state list before the first vault read finishes.
    if (edits.refreshing && saved.isEmpty()) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    val pinned = if (saved.isEmpty()) null else model.firstCamera
    val ordered = remember(saved, pinned) { orderCameras(saved, pinned) }
    val filtered = remember(ordered, filter) { HomePolicy.filter(ordered, filter, SavedCamera::name, SavedCamera::host) }
    if (showSearch) {
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        OutlinedTextField(
            filter,
            model::search,
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).focusRequester(focus),
            shape = MaterialTheme.shapes.large,
            placeholder = { Text(stringResource(R.string.home_search)) },
            trailingIcon = {
                IconButton(
                    onClick = ::searchToggle,
                ) { Glyph(R.drawable.ic_close, stringResource(R.string.cancel)) }
            },
        )
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (filtered.isNotEmpty() && previewAllowed && !blocked && !edits.refreshing) {
        RunHomeVideo(host, listState, filtered, lenses, previewEpoch, edits.route?.id)
    }
    val inset = 6.dp
    val gap = 8.dp
    val scale = LocalDensity.current.fontScale
    val cardTop = maxOf(54f, 36f * scale + 12f) + QUICK_ROW_DP
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = (maxWidth - inset * 2).value
        val room = (maxHeight - 18.dp - (if (message == 0) 0.dp else 58.dp)).value
        val paired = filtered.size == 2
        val available = (room - if (paired) 2 * cardTop + gap.value else cardTop).coerceAtLeast(112f)
        val aspects = filtered.map { record -> host.board.aspect(record.id, lenses[record.id] ?: 0) }
        val heights = if (paired) {
            homeHeights(width, available, aspects)
        } else {
            aspects.map { homeHeights(width, available, listOf(it)).single() }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = inset, end = inset, top = 7.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            if (message != 0) item { Message() }
            if (saved.isEmpty() && !busy) item { Welcome(true) { navigate(ADD) } }
            if (saved.isNotEmpty() && filtered.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(vertical = 30.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Glyph(R.drawable.ic_search, size = 38, color = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.home_no_matches), style = MaterialTheme.typography.titleMedium)
                    Detail(R.string.home21_noresults)
                    Button(onClick = ::searchToggle) { Text(stringResource(R.string.home21_clear)) }
                }
            }
            itemsIndexed(filtered, key = { _, record -> homeRowKey(record.id) }) { index, record ->
                Record(record, previewAllowed, heights[index].dp)
            }
            if (!hasSpace) item { Detail(R.string.at_capacity) }
        }
    }
}

@Composable
private fun CameraPage.Message() {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(message),
            Modifier.weight(1f),
            color =
                if (message ==
                    R.string.saved_ok
                ) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
        )
        IconButton(
            onClick = model::clearMessage,
        ) { Glyph(R.drawable.ic_close, stringResource(R.string.cancel)) }
    }
}

@Composable
private fun CameraPage.Record(
    record: SavedCamera,
    previewAllowed: Boolean,
    liveHeight: Dp,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < MaterialTheme.colorScheme.onBackground.luminance()
    val debug = host.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    val lens = lenses[record.id] ?: 0
    CameraCard(
        CardState(
            record = record,
            pinned = model.firstCamera == record.id,
            lens = lens,
            enabled = previewAllowed && !blocked,
            debug = debug,
        ),
        actions(record, lens, dark),
        HomePicture(
            tile = host.board[record.id]?.takeIf { it.source.lens == lens },
            height = liveHeight,
            retry = host.board::retry,
            editRoute = { edits.route = record },
        ),
    )
}

private fun CameraPage.actions(
    record: SavedCamera,
    lens: Int,
    dark: Boolean,
): CardActions {
    val context = host

    fun launch(activity: Class<*>, archive: Boolean = false, shortcut: CameraShortcut? = null) {
        host.openCardScreen {
            val command = CameraCommand.quick(archive, shortcut)
            if (command != null && SdkEntry.enabled &&
                SdkEntry.dispatch(host, record.id, lens, command)
            ) return@openCardScreen
            val target = Intent(context, activity)
                .putExtra(CameraPreviewActivity.EXTRA_ID, record.id)
                .putExtra(CameraPreviewActivity.EXTRA_LENS, lens)
                .apply {
                    if (archive) putExtra(CameraPreviewActivity.EXTRA_QUICK_ARCHIVE, true)
                    if (shortcut != null) putExtra(CameraPreviewActivity.EXTRA_QUICK_TOOL, shortcut.name)
                }
            if (!archive && shortcut == null && activity == CameraPreviewActivity::class.java) {
                myicsee.app.camera.LiveContinuation.launch(context, target, host.board[record.id], lens)
            } else {
                context.startActivity(target)
            }
        }
    }
    return CardActions(
        tracking = { host.tracking(record.id, dark) },
        xmControls = {
            host.openCardScreen {
                if (lens == 0 && !SdkEntry.dispatch(host, record.id, lens, CameraCommand.CONFIGURE)) {
                    // Show network diagnostics without trying another route.
                    SdkEntry.open(host, record.id)
                }
            }
        },
        xmLink = {
            host.openCardScreen {
                host.startActivity(Intent(host, CloudSettingsActivity::class.java).putExtra(CloudRouter.ID, record.id))
            }
        },
        switch = { model.chooseLens(record, it) },
        open = { launch(CameraPreviewActivity::class.java) },
        archive = { launch(CameraPreviewActivity::class.java, archive = true) },
        shortcut = { launch(CameraPreviewActivity::class.java, shortcut = it) },
        pin = {
            model.pinFirst(record.id.takeIf { it != model.firstCamera })
            if (showSearch) searchToggle()
            listState.requestScrollToItem(0)
        },
        diagnose = { launch(HevcDiagnosticActivity::class.java) },
        rename = { rename = record },
        remove = { remove = record },
    )
}

@Composable
private fun CameraPage.CameraDialogs() {
    edits.route?.let { record ->
        val selected = remember(record.id) { HomeVpn.selected(host, record.id) }
        HomeVpnDialog(record, selected) { edits.route = null }
    }
    rename?.let { record ->
        var name by remember(record.id) { mutableStateOf(record.name.orEmpty()) }
        AlertDialog(
            onDismissRequest = { rename = null },
            title = { Text(stringResource(R.string.rename_camera)) },
            text = {
                OutlinedTextField(name, {
                    name = it.take(CAMERA_NAME_LIMIT)
                }, label = { Text(stringResource(R.string.camera_name)) }, singleLine = true)
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && name.trim() != record.name, onClick = {
                    rename = null
                    operation(R.string.save_error) { ticket ->
                        if (model.setup.rename(ticket, record.id, name)) {
                            model.setup.refreshSaved(ticket)
                        } else {
                            model.report(ticket, R.string.save_error)
                        }
                    }
                }) { Text(stringResource(R.string.rename_confirm)) }
            },
            dismissButton = { TextButton(onClick = { rename = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    remove?.let { record ->
        AlertDialog(
            onDismissRequest = { remove = null },
            title = { Text(record.name ?: stringResource(R.string.remove)) },
            text = { Text(stringResource(R.string.remove_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    remove = null
                    operation(R.string.save_error) { ticket ->
                        if (model.setup.delete(ticket, record.id)) {
                            model.chooseLens(record, 0)
                            if (model.firstCamera == record.id) model.pinFirst(null)
                            model.setup.refreshSaved(ticket)
                            if (model.state.value.saved
                                    .isEmpty()
                            ) {
                                model.search("")
                                showSearch = false
                            }
                        } else {
                            model.report(ticket, R.string.save_error)
                        }
                    }
                }) { Text(stringResource(R.string.remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { remove = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
