package myicsee.app.camera

import android.net.Network
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Rational
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import myicsee.app.R
import kotlin.math.roundToInt

private const val CONNECT_MS = 15_000L
private const val REBUFFER_MS = 12_000L
private const val WATCH_VIDEO_MS = 1_500L
private const val MAX_PIP_ASPECT = 2.39
private const val RATIO_SCALE = 1000
private const val DEFAULT_WIDTH = 16
private const val DEFAULT_HEIGHT = 9

/** One decoder and its deadlines per lens. Ignore callbacks from retired decoders. */
@OptIn(markerClass = [UnstableApi::class])
internal class LiveCameraStream(
    val index: Int,
    private val callbacks: Callbacks,
) : AutoCloseable {
    interface Callbacks {
        fun failed(
            stream: LiveCameraStream,
            @StringRes message: Int,
        )

        fun streaming(stream: LiveCameraStream)

        fun buffering(stream: LiveCameraStream)

        fun audioUnavailable(stream: LiveCameraStream)
    }

    private val main = Handler(Looper.getMainLooper())
    private var lastReport: LivePlaybackReport? = null
    var lastFailure: Int? = null
        private set
    var compatible = false
    private var frame: CameraVideoFrame? = null
    private var player: ExoPlayer? = null
    private var events: Listener? = null
    private var stats: LivePlaybackStats? = null
    private var detached: DetachedVideo? = null

    fun seed(video: DetachedVideo) {
        check(!playing && detached == null)
        detached = video
    }

    fun canDetach(): Boolean {
        val current = player ?: return false
        return ready && rendered && lastFailure == null && !compatible && frame?.texture == null &&
            current.isPlaying && current.volume == 0f && current.playerError == null
    }

    /** Only a live, muted home surface can leave its owner. No audio or replay state is carried. */
    fun detach(): DetachedVideo? {
        val old = player ?: return null
        val metric = stats ?: return null
        val output = frame ?: return null
        val listener = events ?: return null
        if (!canDetach()) return null
        val video = DetachedVideo(old, metric, videoClock)
        player = null
        events = null
        stats = null
        frame = null
        rendered = false
        ready = false
        videoClock = java.util.concurrent.atomic.AtomicLong(-1L)
        main.removeCallbacks(listener)
        return try {
            old.removeListener(listener)
            old.clearVideoSurfaceView(output.surface)
            video
        } catch (_: RuntimeException) {
            video.close()
            null
        }
    }

    private fun resumeVideo(video: DetachedVideo, target: CameraVideoFrame) {
        val current = video.player
        player = current
        frame = target
        stats = video.stats.apply { continued = true }
        videoClock = video.clock
        val listener = Listener(current)
        events = listener
        current.addListener(listener)
        val size = current.videoSize
        target.videoSize(size.width, size.height, size.pixelWidthHeightRatio)
        // Do not expose controls or a live dot until the new surface receives a frame.
        listener.waitForFrame(CONNECT_MS, continued = true)
        bindOutput(current, target)
    }
    val replay get() = stats?.replay
    var videoClock =
        java.util.concurrent.atomic
            .AtomicLong(-1L)
        private set
    var ready = false
        private set
    var rendered = false
        private set
    val playing get() = player != null
    var quality: CameraProfile? = null

    @Suppress("TooGenericExceptionCaught") // Platform players may throw vendor-specific RuntimeExceptions during setup.
    fun open(
        target: CameraVideoFrame,
        profile: CameraProfile,
        route: Network,
        dual: Boolean,
    ) {
        if (playing) return
        clearFailure()
        val error =
            when {
                CameraStreamPolicy.playbackUri(profile) == null -> R.string.camera_preview_credentials
                CameraReachability.network(target.context, profile) != route ->
                    if (HomeVpn.selected(target.context, profile.id)) {
                        R.string.home_vpn_lost
                    } else {
                        R.string.camera_preview_network
                    }
                else -> null
            }
        if (error != null) {
            fail(error)
            return
        }
        try {
            val transferred = detached
            if (transferred != null) {
                detached = null
                resumeVideo(transferred, target)
                return
            }
            videoClock =
                java.util.concurrent.atomic
                    .AtomicLong(-1L)
            frame = target
            val context = target.context
            stats = LivePlaybackStats(SystemClock.elapsedRealtime(), phoneCharge(context), compatible)
            val current =
                Media3LiveFactory.player(
                    context.applicationContext,
                    if (dual) 2 else 1,
                    card = false,
                    remote = HomeVpn.selected(context, profile.id),
                    stats = stats,
                )
            player = current
            bindOutput(current, target)
            current.volume = 0f
            configureTracks(current, false)
            val listener = Listener(current)
            events = listener
            current.addListener(listener)
            if (player === current) {
                current.setMediaSource(Media3LiveFactory.source(target.context, route, profile, stats))
            }
            if (player === current) {
                listener.waitForFrame(if (compatible) COMPATIBLE_CONNECT_MS else CONNECT_MS)
                val clock = videoClock
                current.setVideoFrameMetadataListener { _, _, _, _ -> clock.set(SystemClock.elapsedRealtime()) }
                current.prepare()
            }
            if (player === current) current.play()
        } catch (failure: RuntimeException) {
            fail(LiveFailure.exception(failure))
        }
    }

    fun clearFailure() {
        lastFailure = null
        lastReport = null
    }

    private fun fail(
        @StringRes message: Int,
    ) {
        if (lastFailure != null) return
        lastFailure = message
        events?.let { main.removeCallbacks(it) }
        lastReport = diagnostics()?.copy(finished = true)
        callbacks.failed(this, message)
    }

    fun diagnostics(includeCharge: Boolean = true): LivePlaybackReport? =
        lastReport ?: stats?.let { metric ->
            val buffered = runCatching { player?.totalBufferedDuration }.getOrNull() ?: 0L
            val charge = if (includeCharge) frame?.context?.let(::phoneCharge) else null
            metric.snapshot(SystemClock.elapsedRealtime(), buffered, charge)
        }

    val videoFormat get() = player?.videoFormat

    private fun bindOutput(
        current: ExoPlayer,
        target: CameraVideoFrame,
    ) {
        val texture = target.texture
        if (texture != null) current.setVideoTextureView(texture) else current.setVideoSurfaceView(target.surface)
    }

    fun selectRegion(
        target: CameraVideoFrame,
        next: FrameRegion,
    ) {
        val previous = target.videoOutput
        target.selectRegion(next)
        val current = player
        if (current != null && target === frame && target.videoOutput !== previous) {
            bindOutput(current, target)
        }
    }

    private inner class Listener(
        private val current: ExoPlayer,
    ) : Player.Listener,
        Runnable {
        private var issue: Int? = null
        private val active get() = player === current && lastFailure == null
        private var watchdog = FrameWatchdog()

        fun waitForFrame(delay: Long, continued: Boolean = false) {
            main.removeCallbacks(this)
            main.postDelayed(this, delay)
            this@LiveCameraStream.ready = false
            if (!continued) stats?.buffering()
            callbacks.buffering(this@LiveCameraStream)
        }

        // Media3 can signal ENDED when the final RTP reader times out. Don't infer a login failure.
        private fun stopped(ended: Boolean) {
            val failure = current.playerError?.let(LiveFailure::exception)
            fail(failure ?: LiveFailure.stopped(ended, rendered, issue, compatible))
        }

        override fun run() {
            if (!active) return
            if (!this@LiveCameraStream.ready) {
                stopped(ended = false)
                return
            }
            val checking = current.isPlaying && frame?.isShown == true
            val limit = if (compatible) COMPATIBLE_CONNECT_MS else REBUFFER_MS
            if (watchdog.stale(SystemClock.elapsedRealtime(), videoClock.get(), checking, limit)) {
                stopped(ended = false)
                return
            }
            main.postDelayed(this, WATCH_VIDEO_MS)
        }

        private fun ready() {
            main.removeCallbacks(this)
            if (!this@LiveCameraStream.ready) watchdog = FrameWatchdog()
            main.postDelayed(this, WATCH_VIDEO_MS)
            this@LiveCameraStream.ready = true
            stats?.ready()
            callbacks.streaming(this@LiveCameraStream)
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (!active) return
            // Wait for a terminal event, not an intermediate empty or audio-only track update.
            if (!tracks.isEmpty) issue = LiveFailure.videoIssue(tracks)
            if (!tracks.isTypeSupported(C.TRACK_TYPE_AUDIO)) {
                callbacks.audioUnavailable(this@LiveCameraStream)
            }
        }

        override fun onRenderedFirstFrame() {
            if (!active) return
            val now = SystemClock.elapsedRealtime()
            videoClock.compareAndSet(-1L, now)
            stats?.firstFrame(now)
            rendered = true
            ready()
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (active) {
                frame?.videoSize(videoSize.width, videoSize.height, videoSize.pixelWidthHeightRatio)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (!active) return
            when (playbackState) {
                Player.STATE_IDLE -> Unit
                Player.STATE_ENDED -> stopped(ended = true)
                Player.STATE_BUFFERING -> if (rendered) waitForFrame(if (index == 0) REBUFFER_MS else CONNECT_MS)
                Player.STATE_READY -> if (rendered) ready()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (active) fail(LiveFailure.exception(error))
        }
    }

    private fun configureTracks(
        current: ExoPlayer,
        enabled: Boolean,
    ) {
        current.trackSelectionParameters =
            current.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !enabled)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
    }

    fun audio(enabled: Boolean) {
        val current = player ?: return
        current.volume = 0f
        val attributes =
            AudioAttributes
                .Builder()
                .setUsage(
                    C.USAGE_MEDIA,
                ).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                .build()
        current.setAudioAttributes(attributes, enabled)
        configureTracks(current, enabled)
        if (enabled && player === current) current.volume = 1f
    }

    fun pipRatio(): Rational {
        val size = player?.videoSize
        if (size != null && size.width > 0 && size.height > 0) {
            val full = size.width.toDouble() * size.pixelWidthHeightRatio / size.height
            val aspect = frame?.region?.aspect(full) ?: full
            if (aspect in 1 / MAX_PIP_ASPECT..MAX_PIP_ASPECT) {
                return Rational((aspect * RATIO_SCALE).roundToInt(), RATIO_SCALE)
            }
        }
        return Rational(DEFAULT_WIDTH, DEFAULT_HEIGHT)
    }

    override fun close() {
        detached?.close()
        detached = null
        events?.let { main.removeCallbacks(it) }
        val old = player
        val target = frame
        val listener = events
        player = null
        rendered = false
        ready = false
        videoClock.set(-1L)
        events = null
        stats?.replay?.enable(0, false)
        stats = null
        frame = null
        target?.resetAnalysisVideo()
        if (old != null) {
            if (listener != null) runCatching { old.removeListener(listener) }
            if (target != null) runCatching { old.clearVideoSurface() }
            runCatching { old.release() }
        }
    }
}

@OptIn(markerClass = [UnstableApi::class])
@StringRes
internal fun livePlaybackFailure(code: Int): Int =
    when (code) {
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED,
        -> R.string.live_decoder_busy
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
        -> R.string.live_stream_unsupported
        else -> R.string.camera_preview_failed
    }

internal fun LiveCameraStream.indicator(context: android.content.Context): String {
    val format = videoFormat
    val size = if (format != null && format.width > 0) "${format.width}×${format.height}" else "RTSP"
    val codec =
        when (format?.sampleMimeType) {
            "video/hevc" -> "H.265"
            "video/avc" -> "H.264"
            else -> null
        }
    // This label refreshes every 1.5 s. Battery readings belong to explicit diagnostics only.
    val report = diagnostics(includeCharge = false)
    return listOfNotNull(
        size,
        codec,
        report?.firstFrameMs?.let { context.getString(R.string.live_start_ms, it) },
        report?.let { context.getString(R.string.live_buffer_ms, it.bufferedMs) },
    ).joinToString("  ·  ")
}
