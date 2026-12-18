package myicsee.app.camera

import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import myicsee.app.R
import myicsee.core.DiagnosticSurfaceGate

private const val CENTER_WEIGHT = 0.5f
private const val CONTENT_WEIGHT = 3f
private const val VIDEO_HEIGHT = 9f
private const val VIDEO_WIDTH = 16f

/** Factory must reserve the exclusive camera playback lease before constructing the player,
 * return null when unavailable, and release the external lease before invoking onReleased.
 * No session is created automatically. The screen does not own credentials or the Surface.
 */
internal typealias DiagnosticPlayerFactory = (Surface, Boolean, () -> Unit) -> HevcDiagnosticCameraPlayer?

internal class DiagnosticScreenController(
    private val createPlayer: DiagnosticPlayerFactory,
) {
    private val gate = DiagnosticSurfaceGate()
    private var surface: Surface? = null
    private var player: HevcDiagnosticCameraPlayer? = null
    private var disposed = false
    var status by mutableIntStateOf(R.string.hevc_diag_idle)
        private set
    var width by mutableIntStateOf(0)
        private set
    var height by mutableIntStateOf(0)
        private set
    var firstFrameMs by mutableStateOf<Long?>(null)
        private set
    var canStart by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set

    private fun refresh() {
        if (disposed) return
        busy = gate.busy
        canStart = gate.canBegin() && surface?.isValid == true
    }

    fun resume() {
        gate.resume()
        refresh()
    }

    fun pause() {
        gate.pause()
        stopPlayer()
        refresh()
    }

    fun surfaceReady(value: Surface) {
        if (disposed) return
        if (surface != null && surface !== value) surfaceLost()
        surface = value
        if (value.isValid) {
            gate.surfaceReady()
        } else {
            surfaceLost()
            return
        }
        refresh()
    }

    fun surfaceLost() {
        gate.surfaceLost()
        surface = null
        stopPlayer()
        refresh()
    }

    fun stop() {
        gate.cancel()
        stopPlayer()
        refresh()
    }

    private fun stopPlayer() {
        if (gate.busy) {
            if (!disposed) status = R.string.hevc_diag_stopped
            player?.close()
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        gate.dispose()
        surface = null
        stopPlayer()
    }

    fun start(extended: Boolean = false) {
        val target = surface?.takeIf { it.isValid } ?: return
        val ticket = gate.begin() ?: return
        status = R.string.hevc_diag_connecting
        width = 0
        height = 0
        firstFrameMs = null
        refresh()
        val onReleased = {
            if (gate.finish(ticket)) {
                player = null
                refresh()
            }
        }
        // Construction must not start a worker. Factory is responsible for rolling back
        // any external lease if it cannot return a usable player.
        val current =
            try {
                createPlayer(target, extended, onReleased)
            } catch (_: Exception) {
                null
            }
        if (current == null) {
            status = R.string.hevc_diag_busy
            onReleased()
            return
        }
        player = current
        // Adapter is single-use; start handles worker-start failure and invokes onReleased.
        current.start(
            object : CameraPlayer.Listener {
                override fun onSize(
                    width: Int,
                    height: Int,
                ) {
                    if (gate.accepts(ticket)) {
                        this@DiagnosticScreenController.width = width
                        this@DiagnosticScreenController.height = height
                    }
                }

                override fun onFirstFrame() {
                    if (gate.accepts(ticket)) {
                        status = R.string.hevc_diag_rendering
                        firstFrameMs = current.metrics().firstFrameMs
                    }
                }

                override fun onFailure() {
                    if (gate.accepts(ticket)) status = R.string.hevc_diag_failed
                }

                override fun onEnded() {
                    if (gate.accepts(ticket)) status = R.string.hevc_diag_ended
                }
            },
        )
    }
}

/** Diagnostic screen component; host must already protect its whole window with FLAG_SECURE.
 * Used only from the explicit debug diagnostic Activity; no automatic engine selection.
 */
@Composable
internal fun HevcDiagnosticScreen(
    host: ComponentActivity,
    createPlayer: DiagnosticPlayerFactory,
    onBack: () -> Unit,
) {
    check(host.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    val latestFactory by rememberUpdatedState(createPlayer)
    val controller =
        remember(host) {
            DiagnosticScreenController {
                surface,
                extended,
                released,
                ->
                latestFactory(surface, extended, released)
            }
        }
    BindLifecycle(host, controller)
    Scaffold { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.hevc_diag_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.hevc_diag_note), style = MaterialTheme.typography.bodyMedium)
            DiagnosticVideo(controller)
            Text(stringResource(controller.status), style = MaterialTheme.typography.titleMedium)
            if (controller.width > 0 && controller.height > 0) {
                Text(stringResource(R.string.hevc_diag_size, controller.width, controller.height))
            }
            controller.firstFrameMs?.let { Text(stringResource(R.string.hevc_diag_first_frame, it)) }
            if (controller.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Button(
                enabled = controller.canStart,
                onClick = { controller.start() },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.hevc_diag_start))
            }
            OutlinedButton(enabled = controller.canStart, onClick = {
                controller.start(true)
            }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.hevc_diag_extended))
            }
            Text(stringResource(R.string.hevc_diag_extended_note), style = MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled = controller.busy, onClick = controller::stop, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.hevc_diag_stop))
            }
            TextButton(onClick = {
                controller.stop()
                onBack()
            }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.hevc_diag_back))
            }
        }
    }
}

@Composable
private fun DiagnosticVideo(controller: DiagnosticScreenController) {
    val ratio =
        if (controller.width > 0 && controller.height > 0) {
            (controller.width.toFloat() / controller.height).coerceIn(CENTER_WEIGHT, CONTENT_WEIGHT)
        } else {
            VIDEO_WIDTH / VIDEO_HEIGHT
        }
    Box(
        Modifier.fillMaxWidth().aspectRatio(ratio).background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        AndroidView(
            factory = { context ->
                SurfaceView(context).apply {
                    setSecure(true)
                    contentDescription = context.getString(R.string.hevc_diag_surface)
                    holder.addCallback(
                        object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                controller.surfaceReady(holder.surface)
                            }

                            override fun surfaceChanged(
                                holder: SurfaceHolder,
                                format: Int,
                                width: Int,
                                height: Int,
                            ) {
                                controller.surfaceReady(holder.surface)
                            }

                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                controller.surfaceLost()
                            }
                        },
                    )
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun BindLifecycle(
    host: ComponentActivity,
    controller: DiagnosticScreenController,
) {
    DisposableEffect(host, controller) {
        val lifecycle = host.lifecycle
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> controller.resume()
                    Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> controller.pause()
                    Lifecycle.Event.ON_DESTROY -> controller.dispose()
                    else -> Unit
                }
            }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            controller.dispose()
        }
    }
}
