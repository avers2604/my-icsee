package myicsee.app.camera

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import myicsee.core.DiagnosticPlaybackState
import myicsee.core.DiagnosticResult
import myicsee.core.VideoSessionMetrics

private const val MAX_FRAMES = 300

/**
 * Finite, silent diagnostic adapter. Not a production routing target.
 * Main thread owns callbacks, worker owns codec and socket. Caller must ensure exclusive playback,
 * supply an approved LAN probe and keep the caller-owned secure Surface until onReleased.
 */
internal class HevcDiagnosticCameraPlayer(
    private val probe: HevcLanProbe,
    private val surface: Surface,
    private val maxFrames: Int = 60,
    private val extended: Boolean = false,
    private val onReleased: () -> Unit,
) : CameraPlayer {
    private val main = Handler(Looper.getMainLooper())
    private val state = DiagnosticPlaybackState()
    private var session = VideoSessionMetrics(SystemClock.elapsedRealtime())

    private fun requireMain() {
        check(Looper.myLooper() == Looper.getMainLooper())
    }

    override fun metrics(): myicsee.core.VideoMetrics {
        requireMain()
        return session.snapshot()
    }

    override fun start(listener: CameraPlayer.Listener) {
        requireMain()
        require(maxFrames in 1..MAX_FRAMES)
        check(state.start())
        session = VideoSessionMetrics(SystemClock.elapsedRealtime())
        session.buffering()

        fun complete(success: Boolean) {
            try {
                when (state.finish(success)) {
                    DiagnosticResult.ENDED -> {
                        session.end()
                        listener.onEnded()
                    }
                    DiagnosticResult.FAILED -> {
                        session.fail()
                        listener.onFailure()
                    }
                    DiagnosticResult.NONE -> Unit
                }
            } finally {
                onReleased()
            }
        }
        val worker =
            Thread({
                var success = false
                try {
                    probe.runDecoded(
                        surface,
                        maxFrames,
                        extended = extended,
                        output =
                            HevcLanProbe.Output(
                                onSize = {
                                    width,
                                    height,
                                    ->
                                    main.post { if (state.acceptsEvents()) listener.onSize(width, height) }
                                },
                                renderHandler = main,
                                onRendered = {
                                    if (state.rendered()) {
                                        session.ready()
                                        session.firstFrame(SystemClock.elapsedRealtime())
                                        listener.onFirstFrame()
                                    }
                                },
                            ),
                    )
                    success = true
                } catch (_: Exception) {
                    // No raw transport, endpoint or decoder exception in diagnostics/UI.
                } finally {
                    probe.close()
                    main.post { complete(success) }
                }
            }, "myicsee-hevc-diagnostic")
        try {
            worker.start()
        } catch (_: RuntimeException) {
            probe.close()
            complete(false)
        }
    }

    override fun close() {
        requireMain()
        state.close()
        session.close()
        // Close only the network handle here. Codec is released by its worker.
        probe.close()
    }
}
