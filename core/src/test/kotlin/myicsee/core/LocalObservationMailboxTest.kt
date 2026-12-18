package myicsee.core

fun main() {
    val box = NormalizedBox(.1f, .1f, .9f, .9f)
    val present = PersonObservation(PersonState.PRESENT, box)
    val unavailable = PersonObservation(PersonState.UNAVAILABLE)
    val mailbox = LocalObservationMailbox()
    check(!mailbox.offer(1, 0, present))
    mailbox.start(1)
    check(!mailbox.offer(1, -1, present))
    check(mailbox.offer(1, 100, present))
    check(mailbox.offer(1, 200, unavailable))
    check(!mailbox.offer(1, 100, present))
    check(!mailbox.offer(1, 200, present))
    check(mailbox.take() == LocalObservationEnvelope(1, 200, unavailable))
    check(mailbox.take() == null)
    check(!mailbox.offer(1, 199, present))
    repeat(10000) { check(mailbox.offer(1, 201L + it, present)) }
    check(mailbox.take()?.capturedMs == 10200L)
    check(mailbox.take() == null)
    check(mailbox.offer(1, 10300, present))
    mailbox.start(2)
    check(mailbox.take() == null)
    check(!mailbox.offer(1, 10400, present))
    check(mailbox.offer(2, 0, unavailable))
    mailbox.stop()
    check(mailbox.take() == null)
    check(!mailbox.offer(2, 1, present))
    check(runCatching { mailbox.start(2) }.isFailure)
    mailbox.start(3)
    val threads = List(4) { worker -> Thread {
        repeat(1000) { i -> mailbox.offer(3, (i * 4 + worker).toLong(), present) }
    } }
    threads.forEach(Thread::start)
    threads.forEach(Thread::join)
    check(mailbox.take()?.capturedMs == 3999L)
    check(mailbox.take() == null)
    println("Local observation mailbox fixtures passed")
}
