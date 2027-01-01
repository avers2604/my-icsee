package myicsee.app.camera

import myicsee.core.DvripAttemptGuard.State
import myicsee.core.DvripAttemptGuard.Status
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class ControlAttemptGuardAndroidTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val host = "192.168.9.4"
    private var elapsed = 600_000L
    private var wall = 1_800_000_000_000L
    private var boot = 3
    private fun process() = ControlAttemptGuard({ elapsed }, { wall }, { boot })

    private fun refuse(code: Int = 205) {
        val first = process()
        assertTrue(first.begin(app, host))
        first.finish(app, host, code)
        assertEquals(Status(State.DENIED, 300, code), first.status(app, host))
    }

    @Test
    fun sameBootIgnoresWallClockChangesAndNeverExtendsDeadline() {
        refuse()
        val prefs = app.getSharedPreferences("control_denials_v1", 0)
        val snapshot = prefs.all
        assertEquals(1, snapshot.size)
        assertFalse(snapshot.toString().contains(host))
        wall += 99_000_000L
        elapsed += 2_000
        val restored = process()
        assertEquals(Status(State.DENIED, 298, 205), restored.status(app, host))
        assertFalse(restored.begin(app, host))
        assertTrue(restored.needsReview(app, host))
        assertTrue(restored.begin(app, "192.168.9.5"))
        restored.finish(app, "192.168.9.5", 100)
        restored.confirmSaved(app, host)
        elapsed += 297_999
        assertEquals(Status(State.DENIED, 1, 205), restored.status(app, host))
        assertEquals(snapshot, prefs.all)
        elapsed++
        assertEquals(Status(State.READY), restored.status(app, host))
        assertTrue(restored.needsReview(app, host))
        assertTrue(restored.begin(app, host))
        assertFalse(restored.begin(app, host))
        restored.finish(app, host, 100)
        assertTrue(process().needsReview(app, host))
        assertTrue(restored.begin(app, host))
        restored.confirmSaved(app, host)
        restored.finish(app, host, 100)
        assertFalse(process().needsReview(app, host))
    }

    @Test
    fun restoredSdkDenialSurvivesRebootAndTimeoutButReviewExpires() {
        refuse(-1)
        boot++
        elapsed = 25_000
        wall += 60_000
        val restored = process()
        assertEquals(Status(State.DENIED, 240, -1), restored.status(app, host))
        assertFalse(restored.begin(app, host))
        elapsed += 240_000
        wall += 240_000
        assertTrue(restored.begin(app, host))
        restored.finish(app, host, null)
        assertEquals(Status(State.NETWORK_ERROR, 10), restored.status(app, host))
        assertTrue(restored.needsReview(app, host))
        wall += 86_100_000
        assertFalse(process().needsReview(app, host))
    }

    @Test
    fun rebootWithClockRollbackDoesNotBlockIndefinitely() {
        refuse()
        boot++
        wall -= 3_600_000
        elapsed = 30_000
        assertEquals(Status(State.DENIED, 270, 205), process().status(app, host))
        elapsed = 300_000
        assertEquals(Status(State.READY), process().status(app, host))
    }
}
