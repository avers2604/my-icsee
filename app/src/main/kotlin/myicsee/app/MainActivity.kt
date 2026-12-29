package myicsee.app

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myicsee.app.camera.CameraAccessDenied
import myicsee.app.camera.CameraPreviewActivity
import myicsee.app.camera.CameraProfile
import myicsee.app.camera.CameraShortcut
import myicsee.app.camera.CameraWallActivity
import myicsee.app.camera.CardPreviewView
import myicsee.app.camera.DiscoveryFailure
import myicsee.app.camera.HevcDiagnosticActivity
import myicsee.app.camera.HomeBoard
import myicsee.app.camera.HomeVpn
import myicsee.app.camera.OnvifFailure
import myicsee.app.camera.SavedCamera
import myicsee.app.camera.TrackingSheet
import myicsee.app.camera.homeHeights
import myicsee.app.camera.trackingProfile
import myicsee.app.camera.wallChoices
import myicsee.app.camera.wallPair
import myicsee.core.AppearanceSettings
import myicsee.core.FrameRetention
import myicsee.core.HomeOperationGate
import myicsee.core.HomePolicy
import myicsee.core.HomeTheme
import myicsee.core.PreviewMode
import myicsee.core.PreviewRefresh
import java.io.IOException

private const val CAMERA_NAME_LIMIT = 40
private const val FRAME_BUDGET_MIB = 4L
private const val KIBIBYTE = 1024
private const val MAX_CACHED_FRAMES = 8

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
    internal var liveHome by mutableStateOf(true)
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
        liveHome = savedInstanceState?.getBoolean("live_home", true)
            ?: getSharedPreferences("home_modes", 0).getBoolean("live_start", true)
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
                                settings.refreshSeconds,
                                read is AppearanceRead.Ready && !settingsSaving,
                                read is AppearanceRead.Failed || settingsWriteError,
                                onRefresh = { next -> saveAppearance { appearance.setRefresh(next) } },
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

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("live_home", liveHome)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        model.startSession()
        epoch++
        foreground = true
    }

    internal fun previewEnabled() = previewAllowed

    internal fun acceptsPreview(epoch: Int) = previewAllowed && previewEpoch == epoch

    override fun onResume() {
        super.onResume()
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

private data class PreviewKey(
    val id: String,
    val lens: Int,
)

private data class PreviewRequest(
    val key: PreviewKey,
    val serial: Long,
    val mode: PreviewMode,
)

internal class HomeOptions(
    val theme: HomeTheme,
    val refreshSeconds: Int,
    val settingsEnabled: Boolean,
    val settingsError: Boolean,
    val onRefresh: (Int) -> Unit,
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

private class PreviewFrames {
    val stills = mutableStateMapOf<PreviewKey, PreviewStill>()
    val retention =
        FrameRetention<PreviewKey>(
            MAX_CACHED_FRAMES,
            FRAME_BUDGET_MIB * KIBIBYTE * KIBIBYTE,
        )
    var activePreview by mutableStateOf<PreviewRequest?>(null)
    val failedPreviews = mutableStateMapOf<PreviewKey, Boolean>()
    var autoTarget by mutableStateOf<PreviewKey?>(null)
    var previewSerial by mutableLongStateOf(0L)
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
    val frames: PreviewFrames,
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
    val stills get() = frames.stills
    val failedPreviews get() = frames.failedPreviews
    val retention get() = frames.retention
    var activePreview: PreviewRequest?
        get() = frames.activePreview
        set(value) {
            frames.activePreview = value
        }
    var autoTarget: PreviewKey?
        get() = frames.autoTarget
        set(value) {
            frames.autoTarget = value
        }
    var previewSerial: Long
        get() = frames.previewSerial
        set(value) {
            frames.previewSerial = value
        }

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

    fun visible(k: PreviewKey) =
        (lenses[k.id] ?: 0) == k.lens &&
            listState.layoutInfo.visibleItemsInfo.any { it.key == "saved-" + k.id }

    fun startPreview(
        k: PreviewKey,
        mode: PreviewMode = PreviewMode.STILL,
    ) {
        if (!PreviewRefresh.canRefresh(
                host.previewEnabled(),
                page == CAMERAS,
                visible(k),
                blocked,
                activePreview != null,
            )
        ) {
            return
        }
        host.board.stop()
        failedPreviews.remove(k)
        if (!mode.repeatable) autoTarget = null
        activePreview = PreviewRequest(k, ++previewSerial, mode)
    }

    fun cancelPreview() {
        autoTarget = null
        activePreview = null
    }

    fun toggleLive() {
        host.board.stop()
        cancelPreview()
        host.liveHome = !host.liveHome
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
        cancelPreview()
        stills.clear()
        retention.clear()
        failedPreviews.clear()
        model.search("")
        showSearch = false
        model.navigate(next)
    }

    fun searchToggle() {
        if (showSearch) model.search("")
        showSearch = !showSearch
    }

    fun receive(
        request: PreviewRequest,
        bitmap: Bitmap?,
        previewEpoch: Int,
    ) {
        val k = request.key
        val stale = retention.isClosed() || activePreview != request
        if (stale || !host.acceptsPreview(previewEpoch) || !visible(k)) {
            bitmap?.recycle()
            if (activePreview == request) cancelPreview()
        } else {
            activePreview = null
            val evicted =
                bitmap?.let {
                    retention.admit(
                        k,
                        it.allocationByteCount.toLong(),
                    )
                }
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
    val previews = remember(previewEpoch) { PreviewFrames() }
    val screen = CameraPage(model, host, PageSession(scope, edits), home, previews, listState)
    with(screen) {
// Do not recycle published Compose bitmaps: a previous draw can still hold them.
        DisposableEffect(previewEpoch) {
            onDispose {
                retention.close()
                stills.clear()
            }
        }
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
        PreviewEffects(previewAllowed, options.refreshSeconds)
        Layout(options, previewAllowed, previewEpoch)
        CameraDialogs()
    }
}

@Composable
private fun CameraPage.PreviewEffects(
    previewAllowed: Boolean,
    refreshSeconds: Int,
) {
// A single opt-in target. Wait after completion, not at a fixed overlapping cadence.
    LaunchedEffect(autoTarget, activePreview, refreshSeconds, previewAllowed, page, busy, remove, rename) {
        val target = autoTarget ?: return@LaunchedEffect
        if (!previewAllowed || model.state.value.page != CAMERAS || blocked) {
            autoTarget = null
            return@LaunchedEffect
        }
        if (activePreview != null) return@LaunchedEffect
        delay(PreviewRefresh.delayMillis(refreshSeconds))
        if (autoTarget == target) {
            if (visible(target)) startPreview(target) else autoTarget = null
        }
    }
    WatchVisibility()
}

@Composable
private fun CameraPage.WatchVisibility() {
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
}

@Composable
private fun CameraPage.Layout(
    options: HomeOptions,
    previewAllowed: Boolean,
    previewEpoch: Int,
) {
    BackHandler(enabled = page != CAMERAS || showSearch || activePreview != null) {
        if (!busy) {
            when {
                activePreview != null -> cancelPreview()
                showSearch -> searchToggle()
                else -> navigate(CAMERAS)
            }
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
                    CAMERAS -> CameraList(previewAllowed, previewEpoch, options.refreshSeconds)
                }
            }
        }
    }
}

@Composable
private fun CameraPage.CameraList(
    previewAllowed: Boolean,
    previewEpoch: Int,
    refreshSeconds: Int,
) {
    val ordered = remember(saved, model.firstCamera) { orderCameras(saved, model.firstCamera) }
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
    val live = host.liveHome
    val enabled = previewAllowed && !blocked && activePreview == null && autoTarget == null
    if (live && enabled && !edits.refreshing) {
        RunHomeVideo(host, listState, filtered, lenses, previewEpoch, edits.route?.id)
    }
    val pair = remember(ordered) { wallPair(wallChoices(ordered)) }
    if (!showSearch && saved.isNotEmpty()) {
        CameraModes(live, previewAllowed && !blocked, pair.size == 2 && activePreview == null, ::toggleLive) {
            host.board.stop()
            cancelPreview()
            host.startActivity(
                Intent(host, CameraWallActivity::class.java)
                    .putExtra(CameraWallActivity.FIRST_PAIR, pair.map { it.camera.id }.toTypedArray())
                    .putExtra(CameraWallActivity.FIRST_LENSES, pair.map { lenses[it.camera.id] ?: 0 }.toIntArray()),
            )
        }
    }
    val inset = 14.dp
    val gap = 12.dp
    val scale = LocalDensity.current.fontScale
    val cardTop = maxOf(54f, 36f * scale + 12f) + QUICK_ROW_DP
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = (maxWidth - inset * 2).value
        val room = (maxHeight - 18.dp - (if (message == 0) 0.dp else 58.dp)).value
        val heights =
            if (live) {
                val paired = filtered.size == 2
                val available = (room - if (paired) 2 * cardTop + gap.value else cardTop).coerceAtLeast(112f)
                val aspects = filtered.map { record -> host.board.aspect(record.id, lenses[record.id] ?: 0) }
                if (paired) {
                    homeHeights(width, available, aspects)
                } else {
                    aspects.map { homeHeights(width, available, listOf(it)).single() }
                }
            } else {
                emptyList()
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
            itemsIndexed(filtered, key = { _, record -> "saved-" + record.id }) { index, record ->
                Record(record, previewAllowed, previewEpoch, refreshSeconds, heights.getOrNull(index)?.dp)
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
    previewEpoch: Int,
    refreshSeconds: Int,
    liveHeight: Dp?,
) {
    val context = host
    val dark = MaterialTheme.colorScheme.background.luminance() < MaterialTheme.colorScheme.onBackground.luminance()
    val debug = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    val lens = lenses[record.id] ?: 0
    val k = PreviewKey(record.id, lens)
    val request = activePreview?.takeIf { it.key == k && previewAllowed }

    val preview =
        request?.let {
            remember(it.serial, previewEpoch) {
                CardPreviewView(host, record.id, lens, it.mode) { bitmap ->
                    receive(it, bitmap, previewEpoch)
                }
            }
        }
    CameraCard(
        CardState(
            record = record,
            pinned = model.firstCamera == record.id,
            lens = lens,
            still = if (previewAllowed) stills[k] else null,
            failed = failedPreviews[k] == true,
            request = request?.mode,
            interval = refreshSeconds.takeIf { autoTarget == k },
            enabled =
                previewAllowed && !busy && activePreview == null,
            debug = debug,
        ),
        actions(record, k, dark),
        preview,
        liveHeight?.let {
            HomePicture(
                tile = host.board[record.id]?.takeIf { tile -> tile.source.lens == lens },
                height = it,
                retry = host.board::retry,
                editRoute = { edits.route = record },
            )
        },
    ) {
        if (preview != null) {
            key(preview) {
                AndroidView(
                    factory = { preview.view },
                    modifier =
                        Modifier.fillMaxSize().onGloballyPositioned { position ->
                            if (position.boundsInWindow().isEmpty && activePreview == request) {
                                preview.cancelPreview()
                                cancelPreview()
                            }
                        },
                )
            }
        }
    }
}

private fun CameraPage.actions(
    record: SavedCamera,
    k: PreviewKey,
    dark: Boolean,
): CardActions {
    val context = host

    fun launch(activity: Class<*>, archive: Boolean = false, shortcut: CameraShortcut? = null) {
        if (!host.previewEnabled() || host.isFinishing) return
        host.board.stop()
        cancelPreview()
        context.startActivity(
            Intent(context, activity)
                .putExtra(CameraPreviewActivity.EXTRA_ID, record.id)
                .putExtra(CameraPreviewActivity.EXTRA_LENS, k.lens)
                .apply {
                    if (archive) putExtra(CameraPreviewActivity.EXTRA_QUICK_ARCHIVE, true)
                    if (shortcut != null) putExtra(CameraPreviewActivity.EXTRA_QUICK_TOOL, shortcut.name)
                },
        )
    }
    return CardActions(
        tracking = {
            cancelPreview()
            host.tracking(record.id, dark)
        },
        switch = {
            cancelPreview()
            model.chooseLens(record, it)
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
        archive = { launch(CameraPreviewActivity::class.java, archive = true) },
        shortcut = { launch(CameraPreviewActivity::class.java, shortcut = it) },
        pin = {
            cancelPreview()
            model.pinFirst(record.id.takeIf { it != model.firstCamera })
            if (showSearch) searchToggle()
            listState.requestScrollToItem(0)
        },
        diagnose = { launch(HevcDiagnosticActivity::class.java) },
        rename = {
            cancelPreview()
            rename = record
        },
        remove = {
            cancelPreview()
            remove = record
        },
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
                            stills.keys.filter { it.id == record.id }.forEach {
                                stills.remove(it)
                                retention.remove(it)
                            }
                            failedPreviews.keys.filter { it.id == record.id }.forEach { failedPreviews.remove(it) }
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
