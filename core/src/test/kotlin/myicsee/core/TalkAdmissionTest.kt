package myicsee.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

fun main() {
    val gate = TalkAdmission()
    val first = checkNotNull(gate.tryAcquire())
    check(gate.tryAcquire() == null)
    first.close()
    val second = checkNotNull(gate.tryAcquire())
    first.close()
    check(gate.tryAcquire() == null)
    second.close()
    val start = CountDownLatch(1)
    val attempted = CountDownLatch(16)
    val release = CountDownLatch(1)
    val winners = AtomicInteger()
    val threads = List(16) {
        Thread {
            start.await()
            val lease = gate.tryAcquire()
            if (lease != null) winners.incrementAndGet()
            attempted.countDown()
            release.await()
            lease?.close()
        }.apply { start() }
    }
    start.countDown()
    try {
        check(attempted.await(5, java.util.concurrent.TimeUnit.SECONDS))
        check(winners.get() == 1)
    } finally {
        release.countDown()
        threads.forEach { it.join(5000) }
    }
    checkNotNull(gate.tryAcquire()).close()
    println("Talk admission: exclusive ownership, stale close, and 16 concurrent attempts passed")
}
