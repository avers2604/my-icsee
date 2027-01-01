package myicsee.app.camera

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myicsee.app.Detail
import myicsee.app.Glyph
import myicsee.app.MyICSeeTheme
import myicsee.app.R
import myicsee.app.camera.PersonTracking.Action
import myicsee.app.camera.PersonTracking.Result
import myicsee.app.camera.PersonTracking.State
import java.util.concurrent.atomic.AtomicReference

private const val LOGIN_REFRESH_MS = 1000L

private class Access(
    val user: String,
    val password: String,
    val compatible: Boolean,
    val remember: Boolean,
)

/** A single foreground sheet. No background camera control and no saved credentials in UI state. */
internal class TrackingSheet(
    private val host: Activity,
    private val camera: CameraProfile,
    private val dark: Boolean,
) : AutoCloseable {
    private val dialog = ComponentDialog(host)
    private var advanced: DvripSmartDialog? = null
    private var client: DvripLightingClient? = null
    private var view by mutableStateOf(TrackingView())
    private var access: Access? = null
    private val pending = AtomicReference<DvripDecision<Action>?>()

    @Volatile private var retired = false

    fun show() {
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
        }
        dialog.setOnDismissListener { retire() }
        dialog.setContentView(
            ComposeView(dialog.context).apply {
                isSaveEnabled = false
                setContent {
                    MyICSeeTheme(dark) {
                        TrackingContent(camera.name, view, ::close, ::advanced) {
                            val login = access
                            when {
                                view.busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
                                login == null -> CameraLogin(camera, view.failure, ::read)
                                else -> {
                                    val observed = view
                                    TrackingControls(observed) { action -> submit(observed, action) }
                                }
                            }
                        }
                    }
                }
            },
        )
        dialog.show()
        dialog.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
    }

    private val inactive get() = retired || host.isFinishing || host.isDestroyed

    private fun submit(
        observed: TrackingView,
        action: Action,
    ) {
        if (inactive || observed !== view) return
        if (observed.waiting) {
            if (pending.get()?.send(action) == true) view = TrackingView(busy = true)
        } else if (action == Action.READ) {
            access?.let(::read)
        }
    }

    private fun choose(
        state: State,
        checkNetwork: () -> Unit,
    ): Action {
        val choice = DvripDecision<Action>()
        check(pending.compareAndSet(null, choice))
        try {
            if (retired) throw DvripDecision.Expired()
            host.runOnUiThread {
                if (!retired && pending.get() === choice) view = TrackingView(status = state, waiting = true)
            }
            return choice.await(checkNetwork)
        } finally {
            pending.compareAndSet(choice, null)
            choice.close()
        }
    }

    private fun read(login: Access) {
        if (inactive || client != null) return
        access = login
        val current = DvripLightingClient(host, camera, login.compatible)
        current.rememberOnSuccess(login.remember)
        client = current
        view = TrackingView(busy = true)
        dialog.lifecycleScope.launch {
            try {
                val state =
                    withContext(Dispatchers.IO) {
                        cameraRequest { current.personTracking(login.user, login.password, ::choose) }
                    }
                if (!retired) view = TrackingView(status = state)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: DvripDecision.Expired) {
                if (!retired) {
                    view = TrackingView(status = view.status, failure = R.string.session_tracking_expired)
                    if (view.status == null) access = null
                }
            } catch (failure: java.io.IOException) {
                if (!retired) {
                    access = null
                    view = TrackingView(failure = cameraError(failure, R.string.camera_dvrip_failed))
                }
            } finally {
                current.close()
                if (client === current) client = null
            }
        }
    }

    private fun advanced() {
        if (retired || view.busy) return
        retire()
        dialog.dismiss()
        advanced = DvripSmartDialog(host, camera).also { it.show() }
    }

    private fun retire() {
        retired = true
        pending.getAndSet(null)?.close()
        client?.close()
        client = null
        access = null
    }

    override fun close() {
        retire()
        advanced?.close()
        advanced = null
        dialog.dismiss()
    }
}

internal data class TrackingView(
    val status: State? = null,
    val busy: Boolean = false,
    val failure: Int? = null,
    val waiting: Boolean = false,
)

@Composable
internal fun TrackingContent(
    name: String,
    view: TrackingView,
    close: () -> Unit,
    advanced: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(Modifier.widthIn(max = 640.dp).fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
        Column(
            Modifier
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    Modifier.size(48.dp),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                        Glyph(R.drawable.ic_person)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.appliance_ai), style = MaterialTheme.typography.headlineSmall)
                    Text(
                        name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = close) { Glyph(R.drawable.ic_close, stringResource(R.string.cancel)) }
            }
            Detail(R.string.ai_explain)
            content()
            if (!view.busy && view.failure == null) {
                TextButton(onClick = advanced) { Text(stringResource(R.string.ai_advanced)) }
            }
        }
    }
}

@Composable
private fun CameraLogin(
    camera: CameraProfile,
    failure: Int?,
    read: (Access) -> Unit,
) {
    val context = LocalContext.current
    val access = remember(camera) { CameraVault.controlAccess(context, camera) }
    var compatible by remember(camera) { mutableStateOf(access.compatible) }
    val fields =
        remember(camera) {
            ControlFields(context, camera, access.profile).apply {
                protectControl(access.unreadable, confirmGuest = true)
                onReset { compatible = false }
            }
        }
    val initial = remember(camera, failure) { DvripFeedback.status(context, camera.host()) }
    var blocked by remember(camera, failure) { mutableStateOf(initial) }
    LaunchedEffect(camera, failure) {
        while (blocked != null) {
            delay(LOGIN_REFRESH_MS)
            blocked = DvripFeedback.status(context, camera.host())
        }
    }
    blocked?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (failure != null && initial == null) Detail(failure)
    Text(stringResource(R.string.ai_access, camera.host()), style = MaterialTheme.typography.bodySmall)
    AndroidView(factory = { fields }, modifier = Modifier.fillMaxWidth())
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(compatible, role = Role.Checkbox) { compatible = it },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(compatible, onCheckedChange = null)
        Detail(R.string.dvrip_compat_mode)
    }
    Button(onClick = {
        if (fields.ready()) {
            read(Access(fields.user(), fields.password(), compatible, fields.remember()))
            fields.clear()
        }
    }, enabled = blocked == null, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Text(stringResource(R.string.smart_read))
    }
}

private fun feedback(
    state: State,
    next: Action,
): Int =
    when (state.result) {
        Result.UNCERTAIN -> R.string.smart_uncertain
        Result.CONFLICT -> R.string.smart_not_sent
        Result.VERIFIED -> R.string.ai_saved
        else -> if (next == Action.READ) R.string.ai_unavailable else R.string.ai_observed
    }

private fun confirmation(next: Action): Int =
    when (next) {
        Action.ENABLE_HUMAN -> R.string.ai_detect_confirm
        Action.START -> R.string.ai_start_confirm
        else -> R.string.ai_stop_confirm
    }

@Composable
internal fun TrackingControls(
    view: TrackingView,
    submit: (Action) -> Unit,
) {
    val state = view.status ?: return
    val next = state.next()
    var confirm by remember(state) { mutableStateOf(false) }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            StateLine(R.string.smart_field_human, state.human)
            StateLine(R.string.smart_field_tracking, state.tracking)
        }
    }
    if (!view.waiting) {
        Detail(feedback(state, next))
        view.failure?.let { Detail(it) }
        Button(onClick = { submit(Action.READ) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.session_tracking_new))
        }
        return
    }
    Text(stringResource(R.string.session_choose, DvripDecision.SECONDS), style = MaterialTheme.typography.bodySmall)
    if (confirm) Detail(confirmation(next)) else Detail(feedback(state, next))
    Button(
        onClick = { if (confirm || next == Action.READ) submit(next) else confirm = true },
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) {
        Text(stringResource(if (confirm) R.string.ai_apply else actionLabel(next)))
    }
    if (next != Action.READ) {
        FilledTonalButton(onClick = {
            if (confirm) confirm = false else submit(Action.READ)
        }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(if (confirm) R.string.cancel else R.string.ai_refresh))
        }
    }
}

private fun actionLabel(action: Action) =
    when (action) {
        Action.ENABLE_HUMAN -> R.string.ai_enable_human
        Action.START -> R.string.smart_track_on
        Action.STOP -> R.string.smart_track_off
        Action.READ -> R.string.ai_refresh
    }

@Composable
private fun StateLine(
    label: Int,
    value: Int?,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        val state =
            when (value) {
                1 -> R.string.smart_on
                0 -> R.string.smart_off
                else -> R.string.ai_unknown
            }
        Text(
            stringResource(state),
            style = MaterialTheme.typography.labelLarge,
            color = if (value == 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

internal fun trackingProfile(
    host: Activity,
    id: String,
): CameraProfile? = CameraVault(host).read(id)
