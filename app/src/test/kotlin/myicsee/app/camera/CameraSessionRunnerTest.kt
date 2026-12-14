package myicsee.app.camera

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.Test

class CameraSessionRunnerTest {
    @Test fun cancellationAndPauseKeepWorkerLease() = runBlocking {
        val runner = CameraSessionRunner()
        runner.resume()
        val entered = CompletableDeferred<Unit>()
        val closed = CountDownLatch(1)
        val leave = CountDownLatch(1)
        val closes = AtomicInteger()
        val worker = launch {
            runner.execute { lease ->
                runner.useClient(lease, AutoCloseable { closes.incrementAndGet(); closed.countDown() }) {
                    entered.complete(Unit)
                    check(leave.await(5, TimeUnit.SECONDS))
                }
            }
        }
        try {
            withTimeout(5000) { entered.await() }
            worker.cancel()
            check(withContext(Dispatchers.IO) { closed.await(5, TimeUnit.SECONDS) })
            check(closes.get() == 1)
            check(runCatching { runner.execute { 8 } }.exceptionOrNull() is java.io.IOException)
            runner.pause(); runner.resume()
            check(runCatching { runner.execute { 8 } }.exceptionOrNull() is java.io.IOException)
        } finally { leave.countDown(); worker.cancelAndJoin() }
        check(closes.get() == 1)
        check(runner.execute { lease -> runner.commit(lease) { 9 } } == 9)
    }

    @Test fun pausedWorkerCannotCommitAfterResume() = runBlocking {
        val runner = CameraSessionRunner()
        runner.resume()
        val entered = CompletableDeferred<Unit>()
        val closed = CountDownLatch(1)
        val leave = CountDownLatch(1)
        val committed = AtomicInteger()
        val stale = async {
            runner.execute { lease ->
                runner.useClient(lease, AutoCloseable { closed.countDown() }) {
                    entered.complete(Unit)
                    check(leave.await(5, TimeUnit.SECONDS))
                    runner.commit(lease) { committed.incrementAndGet() }
                }
            }
        }
        try {
            withTimeout(5000) { entered.await() }
            runner.pause(); runner.resume()
            check(closed.count == 0L)
            check(runCatching { runner.execute { 8 } }.exceptionOrNull() is java.io.IOException)
        } finally { leave.countDown() }
        check(runCatching { stale.await() }.exceptionOrNull() is CancellationException)
        check(committed.get() == 0)
        check(runner.execute { 10 } == 10)
    }
}
