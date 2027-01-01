package myicsee.app.camera

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetConsentTest {
    @Test
    fun oneViewCanPublishAndRevocationDiscardsPendingCopies() {
        val policy = WidgetConsent()
        val first = policy.issue()
        val second = policy.issue()
        policy.release(first)
        assertFalse(policy.holds(first))
        assertTrue(policy.holds(second))
        policy.revoke()
        assertFalse(policy.holds(second))
        val third = policy.issue()
        policy.release(third)
        assertFalse(policy.holds(third))
    }

    @Test
    fun missingFutureOrOldFramesCannotReplaceTheSnapshot() {
        assertFalse(WidgetConsent.fresh(-1, 0))
        assertFalse(WidgetConsent.fresh(2, 1))
        assertFalse(WidgetConsent.fresh(0, 1501))
        assertTrue(WidgetConsent.fresh(1000, 2500))
    }
}
