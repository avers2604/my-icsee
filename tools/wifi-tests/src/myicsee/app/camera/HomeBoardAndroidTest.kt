package myicsee.app.camera

import android.os.Looper
import androidx.activity.ComponentActivity
import kotlinx.coroutines.awaitCancellation
import myicsee.app.R
import myicsee.core.PlaybackAdmission
import myicsee.core.PlaybackKind
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Pending reads exercise lifetimes without cameras, credentials, networks, or hardware decoders. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class HomeBoardAndroidTest {
    private val a = WallSource(SavedCamera("a", "Hall", "192.168.10.1", true), 0)
    private val b = WallSource(SavedCamera("b", "Entry", "192.168.10.2", false), 0)
    private val c = WallSource(SavedCamera("c", "Door", "192.168.10.3", false), 0)
    private val main get() = shadowOf(Looper.getMainLooper())

    @Test
    fun startsBothStaysPastMinuteAndOnlyReplacesDepartedTile() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).create().start().resume()
        val gate = PlaybackAdmission()
        val board = HomeBoard(controller.get(), HomeRefusals(), WallAdmission(gate)) { awaitCancellation() }
        try {
            board.show(listOf(a, b))
            val first = checkNotNull(board["a"])
            val second = checkNotNull(board["b"])
            assertTrue(first.active && second.active)
            val frame = checkNotNull(second.frame)
            frame.videoSize(2304, 2592, 1f)
            assertEquals(8.0 / 9, checkNotNull(second.aspect), 0.00001)
            main.idleFor(Duration.ofSeconds(75))
            board.show(listOf(b, a))
            assertSame(first, board["a"])
            assertSame(frame, second.frame)
            board.show(listOf(b, c))
            assertFalse(first.active)
            assertSame(frame, board["b"]?.frame)
            assertTrue(board["c"]!!.active)
            assertEquals(PlaybackKind.FULLSCREEN, gate.current())
            board.stop()
            assertNull(gate.current())
            controller.pause()
            board.show(listOf(a, b))
            assertNull(gate.current())
            controller.resume()
            board.show(listOf(a))
            assertTrue(board["a"]!!.active)
        } finally {
            board.stop()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun viewerHandoffWaitsForLocalLeaseOnlyAndCancelsOutstandingWaits() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).create().start().resume()
        val gate = PlaybackAdmission()
        var reads = 0
        val board = HomeBoard(controller.get(), HomeRefusals(), WallAdmission(gate)) { reads++; awaitCancellation() }
        try {
            val viewer = checkNotNull(gate.tryAcquire(PlaybackKind.FULLSCREEN))
            board.show(listOf(a, b))
            main.idleFor(Duration.ofMillis(240))
            assertEquals(0, reads)
            viewer.close()
            main.idleFor(Duration.ofMillis(200))
            assertEquals(2, reads)
            assertTrue(board["a"]!!.active && board["b"]!!.active)
            board.stop()
            val photo = checkNotNull(gate.tryAcquire(PlaybackKind.CARD))
            board.show(listOf(a))
            board.stop()
            photo.close()
            main.idleFor(Duration.ofSeconds(4))
            assertEquals(2, reads)
            assertNull(gate.current())
        } finally {
            board.stop()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun failedLoginDoesNotBlockAnotherStreamOrRetryOnResume() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).create().start().resume()
        val blocks = HomeRefusals()
        blocks.note(a, R.string.live_rtsp_401)
        val reads = mutableListOf<String>()
        val board = HomeBoard(controller.get(), blocks, WallAdmission(PlaybackAdmission())) {
            reads.add(it)
            awaitCancellation()
        }
        try {
            board.show(listOf(a, b))
            main.idle()
            assertEquals(listOf("b"), reads)
            val old = checkNotNull(board["a"])
            board.stop()
            board.show(listOf(a, b))
            board.retry(old)
            main.idle()
            assertEquals(listOf("b", "b"), reads)
            val current = checkNotNull(board["a"])
            assertEquals(R.string.live_rtsp_401, current.error)
            board.retry(current)
            main.idle()
            assertEquals(listOf("b", "b", "a"), reads)
        } finally {
            board.stop()
            controller.pause().stop().destroy()
        }
    }
}
