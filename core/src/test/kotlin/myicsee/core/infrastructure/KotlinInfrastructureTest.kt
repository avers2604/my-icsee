package myicsee.core.infrastructure

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Dependency smoke tests only; no production camera/network calls. */
@OptIn(ExperimentalCoroutinesApi::class)
class KotlinInfrastructureTest {
    @Test fun cancellationRunsCleanup() = runTest {
        var cleaned = false
        val job = launch {
            try { awaitCancellation() }
            finally { cleaned = true }
        }
        runCurrent()
        assertFalse(cleaned)
        job.cancelAndJoin()
        assertTrue(cleaned)
    }

    @Test fun scheduledWorkUsesVirtualTime() = runTest {
        var done = false
        val job = launch { delay(1000); done = true }
        advanceTimeBy(999)
        assertFalse(done)
        advanceTimeBy(1)
        runCurrent()
        job.join()
        assertTrue(done)
        assertEquals(1000L, testScheduler.currentTime)
    }

    @Test fun stateFlowDeliversNewState() = runTest {
        val state = MutableStateFlow("idle")
        val job = launch { state.value = "ready" }
        assertEquals("ready", state.filter { it != "idle" }.first())
        job.join()
        assertEquals("ready", state.value)
    }
}
