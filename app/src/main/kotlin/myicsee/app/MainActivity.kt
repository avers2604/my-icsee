package myicsee.app

import android.os.Bundle
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import myicsee.app.camera.CardPreviewView
import java.text.DateFormat
import java.util.Date
import android.content.Intent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import myicsee.app.camera.CameraPreviewActivity
import myicsee.app.camera.HevcDiagnosticActivity
import android.content.pm.ApplicationInfo
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import myicsee.core.PreviewRefresh
import myicsee.core.PreviewMode
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.activity.SystemBarStyle
import myicsee.core.HomePolicy
import myicsee.core.FrameRetention
import myicsee.core.HomeTheme
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import myicsee.core.AppearanceSettings
import java.io.IOException
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import myicsee.core.HomeOperationGate
import myicsee.app.camera.Candidate
import myicsee.app.camera.SavedCamera
import myicsee.app.camera.StreamChoice
import myicsee.core.LensPair

class MainActivity : ComponentActivity() {
    private lateinit var model: HomeViewModel
    private var foreground by mutableStateOf(false)
    private var epoch by mutableIntStateOf(0)
    private lateinit var appearance:AppearanceStore
    private var settingsSaving by mutableStateOf(false)
    private var settingsWriteError by mutableStateOf(false)
    private var previewAllowed by mutableStateOf(false)
    private var previewEpoch by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        appearance=AppearanceStore(applicationContext)
        enableEdgeToEdge()
        model = ViewModelProvider(this)[HomeViewModel::class.java]
        setContent {
            val read by appearance.state.collectAsStateWithLifecycle(initialValue=AppearanceRead.Loading)
            val settings=(read as? AppearanceRead.Ready)?.settings ?: AppearanceSettings()
            val dark=settings.theme.dark(isSystemInDarkTheme())
            LaunchedEffect(dark) {
                val style=if(dark)SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else SystemBarStyle.light(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle=style,navigationBarStyle=style)
            }
            MyICSeeTheme(dark) {
                if (foreground) key(epoch) {
                    CameraScreen(model,settings.theme,this@MainActivity,previewAllowed,previewEpoch,
                        settings.refreshSeconds,read is AppearanceRead.Ready && !settingsSaving,
                        read is AppearanceRead.Failed || settingsWriteError,
                        onRefresh={next->saveAppearance{appearance.setRefresh(next)}},
                        onTheme={next->saveAppearance{appearance.setTheme(next)}}
                    )
                }
            }
        }
    }

    private fun saveAppearance(write:suspend ()->Unit){
        if(settingsSaving)return
        settingsSaving=true;settingsWriteError=false
        lifecycleScope.launch{
            try{write()}
            catch(e:CancellationException){throw e}
            catch(_:IOException){settingsWriteError=true}
            finally{settingsSaving=false}
        }
    }

    override fun onStart() {
        super.onStart()
        model.startSession()
        epoch++
        foreground = true
    }

    internal fun acceptsPreview(epoch:Int)=previewAllowed&&previewEpoch==epoch
    override fun onResume(){super.onResume();previewAllowed=true}
    override fun onPause(){previewAllowed=false;previewEpoch++;super.onPause()}

    override fun onStop() {
        foreground = false
        model.stopSession()
        super.onStop()
    }
}

private data class PreviewKey(val id:String,val lens:Int)
private data class PreviewRequest(val key:PreviewKey,val serial:Long,val mode:PreviewMode)
private data class PreviewStill(val bitmap:Bitmap,val receivedAt:Long)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CameraScreen(model: HomeViewModel, theme:HomeTheme, host:MainActivity, previewAllowed:Boolean, previewEpoch:Int,
    refreshSeconds:Int,settingsEnabled:Boolean,settingsError:Boolean,onRefresh:(Int)->Unit,onTheme:(HomeTheme)->Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val home by model.state.collectAsStateWithLifecycle()
    val saved=home.saved
    val busy=home.busy
    val message=home.message
    val page=home.page
    val filter=home.filter
    var cameras by remember { mutableStateOf(emptyList<Candidate>()) }
    var candidate by remember { mutableStateOf<Candidate?>(null) }
    var name by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var choices by remember { mutableStateOf(emptyList<StreamChoice>()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var second by remember { mutableStateOf<String?>(null) }
    var searched by remember { mutableStateOf(false) }
    var inspected by remember { mutableStateOf(false) }
    var approved by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<SavedCamera?>(null) }
    val stills=remember(previewEpoch){mutableStateMapOf<PreviewKey,PreviewStill>()}
    val retention=remember(previewEpoch){FrameRetention<PreviewKey>(8,4L*1024*1024)}
    // Do not recycle published Compose bitmaps: a previous draw can still hold them.
    DisposableEffect(previewEpoch){onDispose{retention.close();stills.clear()}}
    var activePreview by remember(previewEpoch){mutableStateOf<PreviewRequest?>(null)}
    val failedPreviews=remember(previewEpoch){mutableStateMapOf<PreviewKey,Boolean>()}
    var autoTarget by remember(previewEpoch){mutableStateOf<PreviewKey?>(null)}
    val listState=key(page){rememberLazyListState()}
    var previewSerial by remember(previewEpoch){mutableLongStateOf(0L)}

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

    fun operation(error: Int = R.string.setup_error, block: suspend (HomeOperationGate.Ticket) -> Unit) {
        if (activePreview!=null) return
        val ticket=model.beginOperation()?:return
        // UNDISPATCHED enters try/finally even if this composition is canceled immediately.
        scope.launch(start=kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try { block(ticket) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { model.report(ticket,error) }
            finally { model.finishOperation(ticket) }
        }
    }

    LaunchedEffect(Unit) { operation { ticket -> model.refreshSaved(ticket) } }
    val filtered=remember(saved,filter){HomePolicy.filter(saved,filter,SavedCamera::name,SavedCamera::host)}
    fun visible(k:PreviewKey)=listState.layoutInfo.visibleItemsInfo.any{it.key=="saved-"+k.id}
    fun startPreview(k:PreviewKey,mode:PreviewMode=PreviewMode.STILL){
        if(!PreviewRefresh.canRefresh(previewAllowed,page==0,visible(k),busy||remove!=null,activePreview!=null))return
        failedPreviews.remove(k)
        if(!mode.repeatable)autoTarget=null
        activePreview=PreviewRequest(k,++previewSerial,mode)
    }
    // A single opt-in target. Wait after completion, not at a fixed overlapping cadence.
    LaunchedEffect(autoTarget,activePreview,refreshSeconds,previewAllowed,page,busy,remove){
        val target=autoTarget?:return@LaunchedEffect
        if(!previewAllowed||page!=0||busy||remove!=null){autoTarget=null;return@LaunchedEffect}
        if(activePreview!=null)return@LaunchedEffect
        delay(PreviewRefresh.delayMillis(refreshSeconds))
        if(autoTarget==target){
            if(visible(target))startPreview(target) else autoTarget=null
        }
    }
    LaunchedEffect(autoTarget,listState){
        val target=autoTarget?:return@LaunchedEffect
        snapshotFlow{visible(target)}.collect{shown->
            if(!shown&&autoTarget==target){
                autoTarget=null
                if(activePreview?.key==target)activePreview=null
            }
        }
    }
    LaunchedEffect(activePreview,listState){
        val request=activePreview?:return@LaunchedEffect
        snapshotFlow{visible(request.key)}.collect{shown->
            if(!shown&&activePreview==request){activePreview=null;autoTarget=null}
        }
    }
    val tabs=listOf(R.string.home_tab_cameras,R.string.home_tab_add,R.string.home_tab_settings)
    Scaffold(topBar = {
        Column {
            TopAppBar(title = { Text(stringResource(R.string.app_name)) })
            TabRow(selectedTabIndex=page) {
                tabs.forEachIndexed { index,label ->
                    Tab(selected=page==index,enabled=!busy,onClick={
                        if(page!=index&&!busy){
                            if(page==1){clearSetup();cameras=emptyList();searched=false}
                            activePreview=null;autoTarget=null;stills.clear();retention.clear();failedPreviews.clear()
                            model.navigate(index)
                        }
                    },text={Text(stringResource(label),maxLines=1,overflow=TextOverflow.Ellipsis)})
                }
            }
        }
    }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding),contentAlignment=Alignment.TopCenter) {
        key(page) { LazyColumn(
            state=listState,
            modifier = Modifier.widthIn(max=760.dp).fillMaxWidth().fillMaxHeight().imePadding(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if(page==0){
                item {
                    Text(stringResource(R.string.saved_cameras),style=MaterialTheme.typography.headlineSmall)
                    Text(stringResource(R.string.home_count,saved.size),style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    if(message!=0)Text(stringResource(message))
                    if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(saved.isEmpty()){
                        ElevatedCard(Modifier.fillMaxWidth()){
                            Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                                Text(stringResource(R.string.no_saved),style=MaterialTheme.typography.titleMedium)
                                Text(stringResource(R.string.intro),style=MaterialTheme.typography.bodyMedium)
                                Button(enabled=!busy,onClick={model.navigate(1)}){Text(stringResource(R.string.home_tab_add))}
                            }
                        }
                    }else{
                        OutlinedTextField(filter,{model.search(it)},enabled=activePreview==null,label={Text(stringResource(R.string.home_search))},singleLine=true,modifier=Modifier.fillMaxWidth())
                        if(filtered.isEmpty())Text(stringResource(R.string.home_no_matches))
                        Text(stringResource(R.string.preview_auto_interval),style=MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            for(seconds in listOf(30,60,120)){
                                FilterChip(selected=refreshSeconds==seconds,enabled=settingsEnabled,onClick={onRefresh(seconds)},
                                    label={Text(stringResource(R.string.preview_auto_seconds,seconds))})
                            }
                        }
                        if(settingsError)Text(stringResource(R.string.appearance_io_error),color=MaterialTheme.colorScheme.error)
                        if(autoTarget!=null)TextButton(onClick={
                            autoTarget=null;activePreview=null
                        }){Text(stringResource(R.string.preview_auto_stop))}
                        Text(stringResource(R.string.preview_auto_note),style=MaterialTheme.typography.bodySmall)
                    }
                }
                items(filtered,key={"saved-"+it.id}) { record ->
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                                Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.primaryContainer){
                                    Box(Modifier.size(52.dp),contentAlignment=Alignment.Center){
                                        Text(if(record.dualLens)"2" else "1",style=MaterialTheme.typography.headlineSmall,color=MaterialTheme.colorScheme.onPrimaryContainer)
                                    }
                                }
                                Column(Modifier.weight(1f)){
                                    Text(record.name?:stringResource(R.string.unreadable),style=MaterialTheme.typography.titleMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                                    record.host?.let{Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                                    Text(stringResource(if(record.dualLens)R.string.dual_lens else R.string.home_saved_profile),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            for(lens in 0..(if(record.dualLens)1 else 0)){
                                val k=PreviewKey(record.id,lens)
                                val still=stills[k]
                                val request=activePreview?.takeIf{it.key==k}
                                if(record.dualLens)Text(stringResource(if(lens==0)R.string.lens_first_label else R.string.home_preview_second),style=MaterialTheme.typography.labelMedium)
                                if(request!=null&&previewAllowed){
                                    key(request.serial){
                                        AndroidView(factory={
                                            CardPreviewView(host,record.id,lens,request.mode){bitmap->
                                                if(!retention.isClosed()&&activePreview==request&&host.acceptsPreview(previewEpoch)){
                                                    activePreview=null
                                                    if(bitmap==null){
                                                        failedPreviews[k]=true
                                                        if(autoTarget==k)autoTarget=null
                                                    }else{
                                                        val evicted=retention.admit(k,bitmap.allocationByteCount.toLong())
                                                        if(evicted==null){
                                                            bitmap.recycle()
                                                            failedPreviews[k]=true
                                                            if(autoTarget==k)autoTarget=null
                                                        }else{
                                                            evicted.forEach{stills.remove(it)}
                                                            stills[k]=PreviewStill(bitmap,System.currentTimeMillis())
                                                            failedPreviews.remove(k)
                                                        }
                                                    }
                                                }else bitmap?.recycle()
                                            }
                                        },modifier=Modifier.fillMaxWidth().aspectRatio(16f/9f))
                                    }
                                    Text(stringResource(if(request.mode==PreviewMode.LIVE)R.string.preview_live_limit else R.string.preview_loading),style=MaterialTheme.typography.bodySmall)
                                    LinearProgressIndicator(Modifier.fillMaxWidth())
                                    TextButton(onClick={autoTarget=null;activePreview=null}){Text(stringResource(R.string.cancel))}
                                }else{
                                    if(still!=null&&previewAllowed){
                                        Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceVariant){
                                            Image(still.bitmap.asImageBitmap(),contentDescription=stringResource(R.string.home_preview_frame),
                                                contentScale=ContentScale.Fit,modifier=Modifier.fillMaxWidth().aspectRatio(16f/9f))
                                        }
                                        val configuration=LocalConfiguration.current
                                        val timeLabel=remember(still.receivedAt,configuration){DateFormat.getTimeInstance().format(Date(still.receivedAt))}
                                        Text(stringResource(R.string.home_preview_time,timeLabel),
                                            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if(failedPreviews[k]==true)Text(stringResource(R.string.home_preview_failed),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
                                    else if(still!=null)Text(stringResource(R.string.preview_last_success),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.secondary)
                                    else Text(stringResource(R.string.preview_not_checked),style=MaterialTheme.typography.labelSmall)
                                    OutlinedButton(enabled=previewAllowed&&!busy&&activePreview==null&&record.name!=null,
                                        modifier=Modifier.fillMaxWidth(),onClick={
                                            if(autoTarget!=k)autoTarget=null
                                            startPreview(k)
                                        }){Text(stringResource(if(still==null)R.string.home_preview_load else R.string.home_preview_refresh))}
                                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                        OutlinedButton(enabled=previewAllowed&&!busy&&activePreview==null&&record.name!=null,
                                            modifier=Modifier.weight(1f),onClick={startPreview(k,PreviewMode.LIVE)}){Text(stringResource(R.string.preview_live))}
                                        OutlinedButton(enabled=previewAllowed&&!busy&&activePreview==null&&record.name!=null,
                                            modifier=Modifier.weight(1f),onClick={startPreview(k,PreviewMode.JPEG)}){Text(stringResource(R.string.preview_jpeg))}
                                    }
                                    TextButton(enabled=previewAllowed&&!busy&&activePreview==null&&record.name!=null,onClick={
                                        if(autoTarget==k)autoTarget=null
                                        else if(visible(k)){autoTarget=k;startPreview(k)}
                                    }){Text(stringResource(if(autoTarget==k)R.string.preview_auto_stop else R.string.preview_auto_start))}
                                }
                            }
                            Button(enabled=!busy&&activePreview==null&&record.name!=null,modifier=Modifier.fillMaxWidth(),onClick={
                                context.startActivity(Intent(context,CameraPreviewActivity::class.java).putExtra(CameraPreviewActivity.EXTRA_ID,record.id))
                            }){Text(stringResource(R.string.camera_preview))}
                            if(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE!=0){
                                OutlinedButton(enabled=previewAllowed&&!busy&&activePreview==null&&record.name!=null,
                                    modifier=Modifier.fillMaxWidth(),onClick={
                                        autoTarget=null
                                        context.startActivity(Intent(context,HevcDiagnosticActivity::class.java).putExtra(CameraPreviewActivity.EXTRA_ID,record.id))
                                    }){Text(stringResource(R.string.hevc_diag_open))}
                            }
                            TextButton(enabled=!busy&&activePreview==null,onClick={autoTarget=null;remove=record},modifier=Modifier.align(Alignment.End)){Text(stringResource(R.string.remove))}
                        }
                    }
                }
            }
            if(page==1){
            item {
                Text(stringResource(R.string.home_tab_add),style=MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.intro), style = MaterialTheme.typography.bodyLarge)
                Button(enabled = !busy && candidate == null, onClick = {
                    searched = false
                    cameras = emptyList()
                    operation(R.string.error) { ticket ->
                        cameras = model.discover(ticket)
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
                            model.clearMessage()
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
                        operation { ticket ->
                            choices = model.inspect(ticket,camera,user,password)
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
                        operation { ticket ->
                            if (model.save(ticket,camera,name,user,password,token,second)) {
                                clearSetup()
                                model.refreshSaved(ticket)
                                model.savedSuccessfully(ticket)
                            } else model.report(ticket,R.string.save_error)
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.save_camera)) }
                    TextButton(enabled = !busy, onClick = { clearSetup(); model.clearMessage() }) { Text(stringResource(R.string.cancel)) }
                }
            }
            }
            if(page==2){
                item {
                    Text(stringResource(R.string.home_tab_settings),style=MaterialTheme.typography.headlineSmall)
                    ElevatedCard(Modifier.fillMaxWidth()){
                        Column(Modifier.padding(16.dp)){
                            Text(stringResource(R.string.home_appearance),style=MaterialTheme.typography.titleMedium)
                            val choices=listOf(HomeTheme.SYSTEM to R.string.home_theme_system,HomeTheme.LIGHT to R.string.home_theme_light,HomeTheme.DARK to R.string.home_theme_dark)
                            choices.forEach{(value,label)->
                                Row(verticalAlignment=Alignment.CenterVertically){
                                    RadioButton(selected=theme==value,enabled=settingsEnabled,onClick={onTheme(value)})
                                    Text(stringResource(label))
                                }
                            }
                            if(settingsError)Text(stringResource(R.string.appearance_io_error),color=MaterialTheme.colorScheme.error)
                            Text(stringResource(R.string.home_theme_note),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                item {
                    OutlinedCard(Modifier.fillMaxWidth()){
                        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                            Text(stringResource(R.string.home_privacy),style=MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.home_privacy_note),style=MaterialTheme.typography.bodyMedium)
                            Text(stringResource(R.string.home_preview_note),style=MaterialTheme.typography.bodySmall)
                            Text(stringResource(R.string.preview_jpeg_note),style=MaterialTheme.typography.bodySmall)
                            Text(stringResource(R.string.local_warning),style=MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        } }
        }
    }
    remove?.let { record ->
        AlertDialog(onDismissRequest = { remove = null },
            title = { Text(stringResource(R.string.remove)) },
            text = { Text(stringResource(R.string.remove_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    remove = null
                    operation { ticket ->
                        if (model.delete(ticket,record.id)) {
                            stills.keys.filter{it.id==record.id}.forEach{stills.remove(it);retention.remove(it)}
                            failedPreviews.keys.filter{it.id==record.id}.forEach{failedPreviews.remove(it)}
                            model.refreshSaved(ticket)
                        } else model.report(ticket,R.string.save_error)
                    }
                }) { Text(stringResource(R.string.remove)) }
            },
            dismissButton = { TextButton(onClick = { remove = null }) { Text(stringResource(R.string.cancel)) } })
    }
}
