package myicsee.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

fun main(){
    val id="01234567-89ab-cdef-0123-456789abcdef"
    val gate=ObservationAdmission()
    check(gate.tryObserve("invalid")==null)
    val worker=checkNotNull(gate.tryObserve(id))
    check(gate.activeCameraId()==id && gate.isBusy())
    val other = "01234567-89ab-cdef-0123-456789abcdee"
    val host = "192.168.10.13"
    val secondHost = "192.168.10.14"
    check(gate.observing(id, null))
    check(!gate.observing(other, secondHost))
    worker.bindHost(host)
    check(gate.observing(id, host) && gate.observing(other, host))
    check(!gate.observing(other, secondHost) && !gate.observing(other, null))
    check(gate.observing(null, host) && !gate.observing(null, secondHost))
    // UI cancellation is not worker completion: the token remains occupied.
    check(gate.tryObserve(id)==null && gate.tryDiagnostic()==null)
    worker.close()
    check(!gate.observing(id, host))
    val replacement = checkNotNull(gate.tryObserve(other))
    replacement.bindHost(secondHost)
    worker.close()
    check(gate.observing(other, secondHost) && !gate.observing(id, host))
    replacement.close()
    val diagnostic=checkNotNull(gate.tryDiagnostic())
    check(gate.activeCameraId()==null && gate.isBusy())
    check(!gate.observing(id, host) && !gate.observing(null, null))
    worker.close()
    check(gate.tryObserve(id)==null && gate.tryDiagnostic()==null)
    diagnostic.close()
    check(!gate.isBusy())
    val start=CountDownLatch(1);val entered=CountDownLatch(10);val release=CountDownLatch(1)
    val wins=AtomicInteger()
    val threads=(0 until 10).map{i->Thread{
        start.await()
        val lease=if(i%2==0)gate.tryObserve(id) else gate.tryDiagnostic()
        if(lease!=null)wins.incrementAndGet()
        entered.countDown();release.await();lease?.close()
    }.apply{start()}}
    start.countDown();entered.await();val count=wins.get();release.countDown();threads.forEach{it.join()}
    check(count==1 && !gate.isBusy())
    val third = "01234567-89ab-cdef-0123-456789abcded"
    val one = checkNotNull(gate.tryObserve(id, host))
    check(!gate.canObserve(other, host))
    check(gate.tryObserve(other, host) == null)
    check(!one.bindHost(secondHost))
    val two = checkNotNull(gate.tryObserve(other, secondHost))
    check(one.slot != two.slot)
    check(gate.tryObserve(third, "192.168.10.15") == null)
    check(gate.tryDiagnostic() == null)
    check(gate.owner(third, secondHost) === two)
    one.close()
    check(gate.observing(other, secondHost) && !gate.observing(id, host))
    check(!one.bindHost(host))
    val next = checkNotNull(gate.tryObserve(id, host))
    check(next.slot == one.slot && next.token != one.token)
    one.close()
    check(gate.owner(id, host) === next)
    next.close()
    two.close()
    check(!gate.isBusy())

    // Both UUIDs can be reserved while encrypted profiles are loading. Exactly one binds an alias.
    repeat(40) {
        val a = checkNotNull(gate.tryObserve(id))
        val b = checkNotNull(gate.tryObserve(other))
        val ready = CountDownLatch(1)
        val admitted = AtomicInteger()
        val racers = listOf(a, b).map { lease ->
            Thread {
                ready.await()
                if (lease.bindHost(host)) admitted.incrementAndGet()
            }.apply { start() }
        }
        ready.countDown()
        racers.forEach { it.join() }
        check(admitted.get() == 1)
        val granted = checkNotNull(gate.owner(null, host))
        val denied = if (granted === a) b else a
        denied.close()
        check(gate.owner(null, host) === granted && gate.tryDiagnostic() == null)
        granted.close()
        check(!gate.isBusy())
    }
    println("Observation admission checks passed")
}
