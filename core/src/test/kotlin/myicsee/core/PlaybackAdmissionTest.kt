package myicsee.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

fun main() {
    val gate = PlaybackAdmission()
    for (kind in PlaybackKind.entries) {
        val first = checkNotNull(gate.tryAcquire(kind))
        check(gate.current() == kind)
        for (other in PlaybackKind.entries) check(gate.tryAcquire(other) == null)
        first.close()
        check(gate.current() == null)
        val next = checkNotNull(gate.tryAcquire(kind))
        first.close()
        check(gate.current() == kind)
        next.close()
    }
    val archive = ArchiveWorkGate(gate)
    val live = checkNotNull(gate.tryAcquire(PlaybackKind.FULLSCREEN))
    check(archive.tryAcquire() == null)
    live.close()
    val worker = checkNotNull(archive.tryAcquire())
    check(gate.current() == PlaybackKind.ARCHIVE)
    check(gate.tryAcquire(PlaybackKind.HEVC_DIAGNOSTIC) == null)
    check(gate.tryAcquire(PlaybackKind.CARD) == null)
    worker.close()
    val diagnostic = checkNotNull(gate.tryAcquire(PlaybackKind.HEVC_DIAGNOSTIC))
    worker.close()
    check(archive.tryAcquire() == null)
    diagnostic.close()
    val start = CountDownLatch(1)
    val entered = CountDownLatch(12)
    val release = CountDownLatch(1)
    val wins = AtomicInteger()
    val threads = (0 until 12).map { i ->
        Thread {
            start.await()
            val lease = gate.tryAcquire(PlaybackKind.entries[i % PlaybackKind.entries.size])
            if (lease != null) wins.incrementAndGet()
            entered.countDown()
            release.await()
            lease?.close()
        }.apply { start() }
    }
    start.countDown()
    entered.await()
    val count = wins.get()
    release.countDown()
    threads.forEach { it.join() }
    check(count == 1 && gate.current() == null)
    println("Playback admission checks passed")
}
