package myicsee.app.camera

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.TextureView
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import myicsee.core.CardPreviewPolicy
import myicsee.core.PlaybackAdmission
import myicsee.core.PlaybackKind
import myicsee.core.PreviewDelivery
import myicsee.core.PreviewMode
import myicsee.core.PreviewNetworkGuard
import myicsee.core.SnapshotPolicy

private const val CAPTURE_DELAY_MS = 150
private const val CHECK_INTERVAL_MS = 500L
private const val THUMB_EDGE = 960

/** One explicit, silent card preview. Owns the sole card decoder on the main thread. */
internal class CardPreviewView(
    private val host: Activity,
    private val cameraId: String,
    private val lens: Int,
    private val mode: PreviewMode,
    result: (Bitmap?) -> Unit,
) {
    val view: FrameLayout =
        object : FrameLayout(host) {
            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                beginPreview()
            }

            override fun onDetachedFromWindow() {
                cancelPreview()
                super.onDetachedFromWindow()
            }
        }

    private val handler = Handler(Looper.getMainLooper())
    private val texture = TextureView(host)
    private val delivery = PreviewDelivery(result, Bitmap::recycle)
    private var player: CameraPlayer? = null

    @Volatile private var finished = false

    @Volatile private var snapshotClient: OnvifMediaClient? = null
    private var lease: PlaybackAdmission.Lease? = null
    private var registered = false
    private var started = false
    private var rendered = false
    private var window: CardLiveWindow? = null
    var liveSeconds by mutableIntStateOf(0)
        private set
    var extended by mutableStateOf(false)
        private set
    private var dimensions: Pair<Int, Int>? = null
    private var selectedProfile: CameraProfile? = null
    private var networkGuard: PreviewNetworkGuard? = null
    private var jpegWorkerRunning = false
    private val networkCheck =
        object : Runnable {
            override fun run() {
                if (finished) return
                val profile = selectedProfile
                if (profile == null || networkGuard?.check(CameraReachability.network(host, profile)) != true) {
                    finish(null)
                    return
                }
                if (rendered) liveSeconds = window?.secondsLeft(SystemClock.uptimeMillis()) ?: 0
                handler.postDelayed(this, CHECK_INTERVAL_MS)
            }
        }
    private val timeout = Runnable { if (mode == PreviewMode.LIVE && rendered) captureFrame() else finish(null) }
    private val capture = Runnable { captureFrame() }
    private val startTask = Runnable { if (!finished && view.isAttachedToWindow) startCapture() else finish(null) }
    private val deliverTask =
        Runnable {
            if (!view.isAttachedToWindow || host.isFinishing || host.isDestroyed) delivery.invalidate()
            delivery.deliver()
        }

    private fun captureFrame() {
        if (!finished) {
            val profile = selectedProfile
            val size = dimensions
            val valid = profile != null && networkGuard?.check(CameraReachability.network(host, profile)) == true
            val ready = valid && rendered && texture.isAvailable
            val bitmap =
                if (ready && size != null) {
                    runCatching { texture.getBitmap(size.first, size.second) }.getOrNull()
                } else {
                    null
                }
            finish(bitmap)
        }
    }

    private val lifecycle =
        object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(
                activity: Activity,
                state: Bundle?,
            ) = Unit

            override fun onActivityStarted(activity: Activity) = Unit

            override fun onActivityResumed(activity: Activity) = Unit

            override fun onActivityPaused(activity: Activity) {
                if (activity === host) cancelPreview()
            }

            override fun onActivityStopped(activity: Activity) {
                if (activity === host) cancelPreview()
            }

            override fun onActivitySaveInstanceState(
                activity: Activity,
                state: Bundle,
            ) = Unit

            override fun onActivityDestroyed(activity: Activity) {
                if (activity === host) cancelPreview()
            }
        }

    init {
        view.setBackgroundColor(android.graphics.Color.BLACK)
        view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitVideo() }
        view.addView(
            texture,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
        )
    }

    private fun beginPreview() {
        if (started || finished) return
        started = true
        // All view lifecycle calls are on the main thread. Refuse overlap even during Compose detach/recompose.
        lease = PlaybackAdmission.shared.tryAcquire(PlaybackKind.CARD)
        if (lease == null) {
            finish(null)
            return
        }
        host.registerActivityLifecycleCallbacks(lifecycle)
        registered = true
        if (mode == PreviewMode.LIVE) window = CardLiveWindow(SystemClock.uptimeMillis())
        handler.postDelayed(timeout, mode.deadlineMs)
        if (!handler.post(startTask)) finish(null)
    }

    fun extendLive() {
        if (finished || !rendered || !view.isAttachedToWindow) return
        val now = SystemClock.uptimeMillis()
        val remaining = window?.extend(now) ?: return
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, remaining)
        extended = true
        liveSeconds = window?.secondsLeft(now) ?: 0
    }

    private fun fitVideo() {
        val size = dimensions ?: return
        val w = view.width
        val h = view.height
        if (w == 0 || h == 0) return
        val fit = CameraGridPolicy.fit(w, h, size.first.toDouble() / size.second)
        if (texture.width != fit[0] || texture.height != fit[1]) {
            texture.layoutParams = FrameLayout.LayoutParams(fit[0], fit[1], Gravity.CENTER)
        }
    }

    private fun startCapture() {
        try {
            cameraRequest {
                check(!host.isFinishing && !host.isDestroyed) { "Preview host is closing" }
                val owner = checkNotNull(CameraVault(host).read(cameraId)) { "Missing profile" }
                require(CardPreviewPolicy.validLens(lens, owner.hasSecondLens()))
                val profile = if (lens == 0) owner else checkNotNull(owner.secondLens()) { "Missing secondary lens" }
                val network = checkNotNull(CameraReachability.network(host, profile)) { "Local network unavailable" }
                CameraStreamPolicy.playbackUri(profile) ?: error("Preview lease no longer valid")
                selectedProfile = profile
                val guard = PreviewNetworkGuard(network)
                networkGuard = guard
                handler.post(networkCheck)
                if (mode == PreviewMode.JPEG) {
                    startJpeg(profile, network, guard)
                    return
                }
                val current = Media3CameraPlayer(host, network, profile, texture)
                player = current
                current.start(
                    object : CameraPlayer.Listener {
                        override fun onSize(
                            width: Int,
                            height: Int,
                        ) {
                            if (!finished && player === current) {
                                dimensions = CardPreviewPolicy.size(width, height)
                                fitVideo()
                            }
                        }

                        override fun onFirstFrame() {
                            if (finished || player !== current) return
                            rendered = true
                            liveSeconds = window?.secondsLeft(SystemClock.uptimeMillis()) ?: 0
                            handler.removeCallbacks(capture)
                            if (mode == PreviewMode.STILL) handler.postDelayed(capture, CAPTURE_DELAY_MS.toLong())
                        }

                        override fun onFailure() {
                            finish(null)
                        }

                        override fun onEnded() {
                            finish(null)
                        }
                    },
                )
            }
        } catch (_: java.io.IOException) {
            finish(null)
        }
    }

    private fun thumbnail(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(SnapshotPolicy.dimensions(bounds.outWidth, bounds.outHeight))
        val target = checkNotNull(CardPreviewPolicy.size(bounds.outWidth, bounds.outHeight))
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > THUMB_EDGE) sample *= 2
        val decoded =
            BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                },
            )
                ?: return null
        val bitmap = Bitmap.createScaledBitmap(decoded, target.first, target.second, true)
        if (bitmap !== decoded) decoded.recycle()
        return bitmap
    }

    private fun startJpeg(
        profile: CameraProfile,
        network: android.net.Network,
        guard: PreviewNetworkGuard,
    ) {
        if (!profile.hasOnvif()) {
            finish(null)
            return
        }
        jpegWorkerRunning = true
        val worker =
            Thread({
                var bitmap: Bitmap? = null
                try {
                    cameraRequest {
                        if (finished || !guard.check(CameraReachability.network(host, profile))) return@Thread
                        val current =
                            OnvifMediaClient(
                                host,
                                OnvifDiscovery.Result(profile.host(), profile.deviceService),
                                profile.user,
                                profile.password,
                                network,
                                cameraId = profile.id,
                            )
                        snapshotClient = current
                        current.use {
                            if (finished || !guard.check(CameraReachability.network(host, profile))) return@Thread
                            val bytes = current.snapshotJpeg(profile.profileToken)
                            if (finished || !guard.check(CameraReachability.network(host, profile))) return@Thread
                            bitmap = thumbnail(bytes)
                        }
                    }
                } catch (_: java.io.IOException) {
                    bitmap?.recycle()
                    bitmap = null
                } finally {
                    snapshotClient = null
                    val delivered = bitmap
                    handler.post {
                        jpegWorkerRunning = false
                        if (finished) {
                            delivered?.recycle()
                            releaseLease()
                        } else if (!guard.check(CameraReachability.network(host, profile))) {
                            delivered?.recycle()
                            finish(null)
                        } else {
                            finish(delivered)
                        }
                    }
                }
            }, "MyICSee-jpeg-preview")
        try {
            worker.start()
        } catch (e: IllegalThreadStateException) {
            jpegWorkerRunning = false
            throw e
        }
    }

    private fun finish(bitmap: Bitmap?) {
        if (finished) {
            bitmap?.recycle()
            return
        }
        finished = true
        networkGuard?.cancel()
        networkGuard = null
        handler.removeCallbacks(networkCheck)
        val snapshot = snapshotClient
        snapshotClient = null
        runCatching { snapshot?.close() }
        handler.removeCallbacks(timeout)
        handler.removeCallbacks(capture)
        handler.removeCallbacks(startTask)
        if (registered) {
            registered = false
            runCatching { host.unregisterActivityLifecycleCallbacks(lifecycle) }
        }
        val old = player
        player = null
        runCatching { old?.close() }
        selectedProfile = null
        dimensions = null
        if (!jpegWorkerRunning) releaseLease()
        if (delivery.complete(bitmap) && !handler.post(deliverTask)) delivery.abandon()
    }

    private fun releaseLease() {
        lease?.close()
        lease = null
    }

    fun cancelPreview() {
        delivery.invalidate()
        finish(null)
    }
}
