package myicsee.app.camera

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import myicsee.core.PlaybackAdmission
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** Never carry an old login, profile, or alternate lens into a new viewer. */
internal fun matchingLiveProfile(before: CameraProfile, after: CameraProfile): Boolean =
    before.id == after.id && before.endpoint == after.endpoint &&
        before.password == after.password && before.user == after.user &&
        before.deviceService == after.deviceService && before.profileToken == after.profileToken &&
        before.firstSource == after.firstSource && before.secondSource == after.secondSource &&
        before.secondToken == after.secondToken && before.secondEndpoint == after.secondEndpoint

internal fun freshHandoff(elapsed: Long): Boolean = elapsed in 0L..1_500L

/** Detached muted decoder. No Activity, listener for the old UI, view or image is retained. */
@OptIn(markerClass = [UnstableApi::class])
internal class DetachedVideo(
    val player: ExoPlayer,
    val stats: LivePlaybackStats,
    val clock: AtomicLong,
) : AutoCloseable {
    fun usable(): Boolean = player.playerError == null && player.playbackState == Player.STATE_READY

    override fun close() {
        stats.replay.enable(0, false)
        runCatching { player.release() }
    }
}

/** Main thread only. Hold the admission ticket until the new owner has the original lease. */
internal class PendingVideo(
    private val video: DetachedVideo,
    private val ticket: WallAdmission.Ticket,
    private val profile: CameraProfile,
    val link: StreamLink,
) : AutoCloseable {
    private val started = SystemClock.elapsedRealtime()

    fun claim(
        context: Context,
        target: CameraProfile,
        index: Int,
        stream: LiveCameraStream,
    ): PlaybackAdmission.Lease? {
        val ok = index == ticket.source.lens && matchingLiveProfile(profile, target) &&
            freshHandoff(SystemClock.elapsedRealtime() - started) && video.usable() &&
            link == StreamLink.current(context, target.id, target.host())
        val lease = if (ok) ticket.takeLease() else null
        if (lease == null) close() else stream.seed(video)
        return lease
    }

    override fun close() {
        video.close()
        ticket.close()
    }
}

/** The opaque, single-use token is the only handoff data sent to the private activity. */
internal object LiveContinuation {
    private const val EXTRA = "myicsee.home.live"
    private const val GRACE_MS = 1_500L
    private val main = Handler(Looper.getMainLooper())
    private var pending: PendingVideo? = null
    private var key: String? = null
    private val expire = Runnable { clear()?.close() }

    private fun clear(): PendingVideo? {
        main.removeCallbacks(expire)
        val old = pending
        pending = null
        key = null
        return old
    }

    fun launch(context: Context, intent: Intent, tile: CameraWallTile?, lens: Int) {
        if (tile == null || tile.source.lens != lens || !tile.canTransfer() || CloudProvider.AVAILABLE) {
            context.startActivity(intent)
            return
        }
        val token = UUID.randomUUID().toString()
        // If Android rejects the launch the original tile still owns its stream.
        context.startActivity(intent.putExtra(EXTRA, token))
        val next = tile.detach() ?: return
        clear()?.close()
        pending = next
        key = token
        main.postDelayed(expire, GRACE_MS)
    }

    fun requested(intent: Intent): Boolean = intent.hasExtra(EXTRA)

    fun take(intent: Intent): PendingVideo? {
        val token = intent.getStringExtra(EXTRA) ?: return null
        intent.removeExtra(EXTRA)
        return if (key == token) clear() else null
    }
}
