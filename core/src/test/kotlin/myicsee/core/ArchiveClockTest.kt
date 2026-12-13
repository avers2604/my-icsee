package myicsee.core
fun main() {
    val clock=ArchiveClock()
    check(clock.next(25)==0L)
    check(clock.next(25)==40000L)
    check(clock.next(25)==80000L)
    val exact=ArchiveClock()
    repeat(30){exact.next(30)}
    check(exact.next(30)==1000000L)
    val change=ArchiveClock()
    check(change.next(25)==0L)
    check(change.next(10)==40000L)
    check(change.next(10)==140000L)
    check(runCatching{change.next(0)}.isFailure)
    check(runCatching{change.next(32)}.isFailure)
    val limited=ArchiveClock()
    repeat(60){limited.next(1)}
    check(limited.next(1)==null)
    println("ArchiveClock: 10 checks passed")
}
