package myicsee.app

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import myicsee.app.camera.*
import myicsee.core.*
import java.io.IOException

class MainActivity : ComponentActivity() {
    private lateinit var model: HomeViewModel
    private var foreground by mutableStateOf(false)
    private var epoch by mutableIntStateOf(0)
    private lateinit var appearance: AppearanceStore
    private var settingsSaving by mutableStateOf(false)
    private var settingsWriteError by mutableStateOf(false)
    private var previewAllowed by mutableStateOf(false)
    private var previewEpoch by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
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
                            settings.theme,
                            this@MainActivity,
                            previewAllowed,
                            previewEpoch,
                            settings.refreshSeconds,
                            read is AppearanceRead.Ready && !settingsSaving,
                            read is AppearanceRead.Failed || settingsWriteError,
                            onRefresh = { next -> saveAppearance { appearance.setRefresh(next) } },
                            onTheme = { next -> saveAppearance { appearance.setTheme(next) } },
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

    internal fun acceptsPreview(epoch: Int) = previewAllowed && previewEpoch == epoch

    override fun onResume() {
        super.onResume()
        previewAllowed = true
    }

    override fun onPause() {
        previewAllowed = false
        previewEpoch++
        super.onPause()
    }

    override fun onStop() {
        foreground = false
        model.stopSession()
        super.onStop()
    }
}

private data class PreviewKey(
    val id: String,
    val lens: Int,
)

private data class PreviewRequest(
    val key: PreviewKey,
    val serial: Long,
    val mode: PreviewMode,
)

@Composable
private fun CameraScreen(
    model: HomeViewModel,
    theme: HomeTheme,
    host: MainActivity,
    previewAllowed: Boolean,
    previewEpoch: Int,
    refreshSeconds: Int,
    settingsEnabled: Boolean,
    settingsError: Boolean,
    onRefresh: (Int) -> Unit,
    onTheme: (HomeTheme) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val home by model.state.collectAsStateWithLifecycle()
    val saved = home.saved
    val busy = home.busy
    val message = home.message
    val page = home.page
    val filter = home.filter
    var rename by remember { mutableStateOf<SavedCamera?>(null) }
    var showSearch by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    val lenses = remember { mutableStateMapOf<String, Int>() }
    var remove by remember { mutableStateOf<SavedCamera?>(null) }
    val stills = remember(previewEpoch) { mutableStateMapOf<PreviewKey, PreviewStill>() }
    val retention = remember(previewEpoch) { FrameRetention<PreviewKey>(8, 4L * 1024 * 1024) }
    // Do not recycle published Compose bitmaps: a previous draw can still hold them.
    DisposableEffect(previewEpoch) {
        onDispose {
            retention.close()
            stills.clear()
        }
    }
    var activePreview by remember(previewEpoch) { mutableStateOf<PreviewRequest?>(null) }
    val failedPreviews = remember(previewEpoch) { mutableStateMapOf<PreviewKey, Boolean>() }
    var autoTarget by remember(previewEpoch) { mutableStateOf<PreviewKey?>(null) }
    val listState = key(page) { rememberLazyListState() }
    var previewSerial by remember(previewEpoch) { mutableLongStateOf(0L) }

    fun operation(
        error: Int = R.string.setup_error,
        block: suspend (HomeOperationGate.Ticket) -> Unit,
    ) {
        if (activePreview != null) return
        val ticket = model.beginOperation() ?: return
        // UNDISPATCHED enters try/finally even if this composition is canceled immediately.
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                block(ticket)
            } catch (
                e: CancellationException,
            ) {
                throw e
            } catch (_: Exception) {
                model.report(ticket, error)
            } finally {
                model.finishOperation(ticket)
            }
        }
    }

    LaunchedEffect(Unit) { operation { ticket -> model.refreshSaved(ticket) } }
    val filtered = remember(saved, filter) { HomePolicy.filter(saved, filter, SavedCamera::name, SavedCamera::host) }

    fun visible(k: PreviewKey) =
        (lenses[k.id] ?: 0) == k.lens &&
            listState.layoutInfo.visibleItemsInfo.any { it.key == "saved-" + k.id }

    fun startPreview(
        k: PreviewKey,
        mode: PreviewMode = PreviewMode.STILL,
    ) {
        if (!PreviewRefresh.canRefresh(
                previewAllowed,
                page == CAMERAS,
                visible(k),
                busy || remove != null || rename != null,
                activePreview != null,
            )
        ) {
            return
        }
        failedPreviews.remove(k)
        if (!mode.repeatable) autoTarget = null
        activePreview = PreviewRequest(k, ++previewSerial, mode)
    }
    // A single opt-in target. Wait after completion, not at a fixed overlapping cadence.
    LaunchedEffect(autoTarget, activePreview, refreshSeconds, previewAllowed, page, busy, remove, rename) {
        val target = autoTarget ?: return@LaunchedEffect
        if (!previewAllowed || page != CAMERAS || busy || remove != null || rename != null) {
            autoTarget = null
            return@LaunchedEffect
        }
        if (activePreview != null) return@LaunchedEffect
        delay(PreviewRefresh.delayMillis(refreshSeconds))
        if (autoTarget == target) {
            if (visible(target)) startPreview(target) else autoTarget = null
        }
    }
    LaunchedEffect(autoTarget, listState) {
        val target = autoTarget ?: return@LaunchedEffect
        snapshotFlow { visible(target) }.collect { shown ->
            if (!shown && autoTarget == target) {
                autoTarget = null
                if (activePreview?.key == target) activePreview = null
            }
        }
    }
    LaunchedEffect(activePreview, listState) {
        val request = activePreview ?: return@LaunchedEffect
        snapshotFlow { visible(request.key) }.collect { shown ->
            if (!shown && activePreview == request) {
                activePreview = null
                autoTarget = null
            }
        }
    }

    fun cancelPreview() {
        autoTarget = null
        activePreview = null
    }

    fun navigate(next: Int) {
        if (next == page || busy) return
        cancelPreview()
        stills.clear()
        retention.clear()
        failedPreviews.clear()
        lenses.clear()
        model.search("")
        showSearch = false
        model.navigate(next)
    }

    fun searchToggle() {
        if (showSearch) model.search("")
        showSearch = !showSearch
    }
    BackHandler(enabled = page != CAMERAS || showSearch || activePreview != null) {
        if (!busy) {
            when {
                activePreview != null -> cancelPreview()
                showSearch -> searchToggle()
                else -> navigate(CAMERAS)
            }
        }
    }
    val hasSpace = saved.size < CameraProfile.LIMIT
    val debug = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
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
                    ::navigate,
                    ::searchToggle,
                    { reload++ },
                )
                when (page) {
                    EVENTS -> EventScreen(saved, reload) { navigate(CAMERAS) }
                    ADD -> SetupScreen(model, busy, message, ::operation)
                    SETTINGS ->
                        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
                            item { SettingsPanels(theme, refreshSeconds, settingsEnabled, settingsError, onTheme, onRefresh) }
                        }
                    CAMERAS -> {
                        if (showSearch) {
                            val focus = remember { FocusRequester() }
                            LaunchedEffect(Unit) { focus.requestFocus() }
                            OutlinedTextField(
                                filter,
                                model::search,
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus),
                                placeholder = { Text(stringResource(R.string.home_search)) },
                                trailingIcon = {
                                    IconButton(onClick = ::searchToggle) { Glyph(R.drawable.ic_close, stringResource(R.string.cancel)) }
                                },
                            )
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            if (message != 0) {
                                item {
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
                            }
                            if (saved.isEmpty() && !busy) item { Welcome(true) { navigate(ADD) } }
                            if (saved.isNotEmpty() && filtered.isEmpty()) item { Detail(R.string.home_no_matches) }
                            items(filtered, key = { "saved-" + it.id }) { record ->
                                val lens = lenses[record.id] ?: 0
                                val k = PreviewKey(record.id, lens)
                                val request = activePreview?.takeIf { it.key == k && previewAllowed }

                                fun launch(activity: Class<*>) {
                                    cancelPreview()
                                    context.startActivity(Intent(context, activity).putExtra(CameraPreviewActivity.EXTRA_ID, record.id))
                                }
                                CameraCard(
                                    record = record,
                                    lens = lens,
                                    still = if (previewAllowed) stills[k] else null,
                                    failed = failedPreviews[k] == true,
                                    request = request?.mode,
                                    interval = refreshSeconds.takeIf { autoTarget == k },
                                    enabled =
                                        previewAllowed && !busy && activePreview == null,
                                    debug = debug,
                                    switch = {
                                        cancelPreview()
                                        lenses[record.id] = it
                                    },
                                    preview = { mode ->
                                        if (autoTarget != k) autoTarget = null
                                        startPreview(k, mode)
                                    },
                                    toggleAuto = {
                                        if (autoTarget == k) {
                                            cancelPreview()
                                        } else if (visible(k)) {
                                            autoTarget = k
                                            startPreview(k)
                                        }
                                    },
                                    cancel = ::cancelPreview,
                                    open = { launch(CameraPreviewActivity::class.java) },
                                    diagnose = { launch(HevcDiagnosticActivity::class.java) },
                                    rename = {
                                        cancelPreview()
                                        rename = record
                                    },
                                    remove = {
                                        cancelPreview()
                                        remove = record
                                    },
                                ) {
                                    if (request != null) {
                                        key(request.serial) {
                                            AndroidView(factory = {
                                                CardPreviewView(host, record.id, lens, request.mode) { bitmap ->
                                                    if (retention.isClosed() ||
                                                        activePreview != request ||
                                                        !host.acceptsPreview(previewEpoch) ||
                                                        !visible(k)
                                                    ) {
                                                        bitmap?.recycle()
                                                        if (activePreview == request) cancelPreview()
                                                    } else {
                                                        activePreview = null
                                                        val evicted = bitmap?.let { retention.admit(k, it.allocationByteCount.toLong()) }
                                                        if (bitmap == null || evicted == null) {
                                                            bitmap?.recycle()
                                                            failedPreviews[k] = true
                                                            if (autoTarget == k) autoTarget = null
                                                        } else {
                                                            evicted.forEach { stills.remove(it) }
                                                            stills[k] = PreviewStill(bitmap, System.currentTimeMillis())
                                                            failedPreviews.remove(k)
                                                        }
                                                    }
                                                }
                                            }, modifier = Modifier.fillMaxSize())
                                        }
                                    }
                                }
                            }
                            if (!hasSpace) item { Detail(R.string.at_capacity) }
                        }
                    }
                }
            }
        }
    }
    rename?.let { record ->
        var name by remember(record.id) { mutableStateOf(record.name.orEmpty()) }
        AlertDialog(
            onDismissRequest = { rename = null },
            title = { Text(stringResource(R.string.rename_camera)) },
            text = {
                OutlinedTextField(name, { name = it.take(40) }, label = { Text(stringResource(R.string.camera_name)) }, singleLine = true)
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && name.trim() != record.name, onClick = {
                    rename = null
                    operation(R.string.save_error) { ticket ->
                        if (model.rename(ticket, record.id, name)) {
                            model.refreshSaved(ticket)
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
                        if (model.delete(ticket, record.id)) {
                            stills.keys.filter { it.id == record.id }.forEach {
                                stills.remove(it)
                                retention.remove(it)
                            }
                            failedPreviews.keys.filter { it.id == record.id }.forEach { failedPreviews.remove(it) }
                            lenses.remove(record.id)
                            model.refreshSaved(ticket)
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
