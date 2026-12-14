package myicsee.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

fun main(){
    val id="01234567-89ab-cdef-0123-456789abcdef"
    val gate=ObservationAdmission()
    check(gate.tryObserve("invalid")==null)
    val worker=checkNotNull(gate.tryObserve(id))
    check(gate.activeCameraId()==id && gate.isBusy())
    // UI cancellation is not worker completion: the token remains occupied.
    check(gate.tryObserve(id)==null && gate.tryDiagnostic()==null)
    worker.close()
    val diagnostic=checkNotNull(gate.tryDiagnostic())
    check(gate.activeCameraId()==null && gate.isBusy())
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
    println("Observation admission checks passed")
}
