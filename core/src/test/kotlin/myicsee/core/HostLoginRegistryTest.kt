package myicsee.core

fun main() {
    var now = 0L
    val gates = HostLoginRegistry({ now }, 2)
    repeat(10) { check(gates.snapshot("host-$it") == LoginSnapshot()) }
    check(gates.retainedCount() == 0)
    check(gates.begin("a"))
    check(!gates.begin("a"))
    check(gates.begin("b"))
    check(!gates.begin("c"))
    gates.finish("a", LoginResult.LOCKED)
    gates.finish("b", LoginResult.NETWORK_ERROR)
    check(gates.snapshot("a") == LoginSnapshot(denied = true, remainingMillis = 300_000))
    check(gates.snapshot("b") == LoginSnapshot(remainingMillis = 10_000))
    check(gates.snapshot("c") == null)
    check(!gates.begin("c"))
    now = 9_999
    check(!gates.begin("b") && !gates.begin("c"))
    now++
    check(gates.snapshot("c") == LoginSnapshot())
    check(gates.retainedCount() == 2)
    check(gates.begin("c"))
    check(!gates.begin("a"))
    gates.finish("c", LoginResult.SUCCESS)
    repeat(1000) { i ->
        val host = "host-$i"
        check(gates.begin(host))
        gates.finish(host, LoginResult.SUCCESS)
        check(gates.retainedCount() <= 2)
    }
    check(!gates.begin("a"))
    now = 300_000
    check(gates.begin("a"))
    gates.finish("a", LoginResult.REJECTED)
    check(gates.begin("b"))
    gates.finish("b", LoginResult.LOCKED)
    now += 300_000
    check(gates.begin("c"))
    check(!gates.begin("a"))
    gates.finish("c", LoginResult.SUCCESS)
    check(!gates.begin("") && !gates.begin("x".repeat(256)))
    check(gates.retainedCount() <= 2)
    check(runCatching { gates.finish("unknown", LoginResult.SUCCESS) }.isFailure)

    check(gates.needsCredentials("a"))
    check(gates.snapshot("a") == LoginSnapshot(denied = true))
    gates.credentialsChanged("b")
    check(!gates.begin("a"))
    gates.credentialsChanged("a")
    check(gates.snapshot("a") == LoginSnapshot())
    check(!gates.needsCredentials("a") && gates.begin("a"))
    gates.credentialsChanged("a")
    check(!gates.begin("a"))
    gates.finish("a", LoginResult.LOCKED)
    gates.credentialsChanged("a")
    check(!gates.begin("a"))

    val concurrent = HostLoginRegistry({ 0L }, 1)
    val start = java.util.concurrent.CountDownLatch(1)
    val winners = java.util.concurrent.atomic.AtomicInteger()
    val workers = List(16) {
        Thread {
            start.await()
            if (concurrent.begin("same")) winners.incrementAndGet()
        }.apply { start() }
    }
    start.countDown()
    workers.forEach { it.join(5000); check(!it.isAlive) }
    check(winners.get() == 1)
    concurrent.finish("same", LoginResult.SUCCESS)
    check(concurrent.retainedCount() == 0)
    println("Host login registry: capacity, expiry, preserved rejection, 1000 successes and concurrent admission passed")
}
