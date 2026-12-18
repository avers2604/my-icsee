package myicsee.core

fun main() {
    val session = LocalDetectionSession()
    val person = LocalDetection(DetectionKind.PERSON, .9f, NormalizedBox(.2f, .2f, .7f, .8f))
    val unavailable = PersonObservation(PersonState.UNAVAILABLE)
    session.start(1)
    fun good(t: Long) = session.finish(checkNotNull(session.tryAcquire(1, t, t)), t, listOf(person))
    check(good(100)?.state == PersonState.CONFIRMING)
    check(good(350)?.state == PersonState.CONFIRMING)
    check(good(600)?.state == PersonState.PRESENT)
    val busy = checkNotNull(session.tryAcquire(1, 850, 850))
    check(session.rejectFrame(1, 900, 900) == unavailable)
    check(session.current(900) == unavailable)
    check(session.rejectFrame(1, 900, 901) == null)
    check(session.rejectFrame(1, 899, 901) == null)
    check(session.rejectFrame(2, 901, 901) == null)
    check(session.rejectFrame(1, 903, 902) == null)
    check(session.tryAcquire(1, 1100, 1100) == null) // worker still owns slot
    check(session.finish(busy, 1100, listOf(person)) == null)
    check(session.tryAcquire(1, 900, 1100) == null)
    check(good(1101)?.state == PersonState.CONFIRMING)
    check(good(1351)?.state == PersonState.CONFIRMING)
    check(good(1601)?.state == PersonState.PRESENT)
    check(session.rejectFrame(1, 1600, 1601) == null)
    check(session.rejectFrame(1, 1602, 2103) == null) // expired
    session.start(2)
    check(session.rejectFrame(1, 2200, 2200) == null)
    check(session.rejectFrame(2, 2200, 2200) == unavailable)
    session.stop()
    check(session.rejectFrame(2, 2201, 2201) == null)
    println("Local frame rejection fixtures passed")
}
