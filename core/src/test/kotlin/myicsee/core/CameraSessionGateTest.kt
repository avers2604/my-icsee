package myicsee.core

fun main() {
    class Resource : AutoCloseable {
        var closes = 0
        override fun close() { closes++ }
    }
    val gate = CameraSessionGate()
    check(gate.begin() == null)
    gate.resume()
    val first = checkNotNull(gate.begin())
    check(gate.begin() == null)
    val resource = Resource()
    check(gate.attach(first, resource))
    check(gate.commit(first) { 17 } == 17)
    gate.pause()
    check(resource.closes == 1)
    gate.resume()
    check(gate.begin() == null)
    check(!gate.isCurrent(first))
    check(runCatching { gate.commit(first) { error("must not execute") } }.exceptionOrNull() is java.util.concurrent.CancellationException)
    gate.cancel(first)
    check(resource.closes == 1)
    gate.finish(first)
    val second = checkNotNull(gate.begin())
    gate.finish(first)
    check(gate.isCurrent(second))
    gate.cancel(second)
    val rejected = Resource()
    check(!gate.attach(second, rejected))
    check(rejected.closes == 0) // caller owns a rejected resource
    rejected.close()
    check(gate.begin() == null)
    gate.finish(second)
    val third = checkNotNull(gate.begin())
    val next = Resource()
    check(gate.attach(third, next))
    gate.closeClient(third)
    check(next.closes == 1)
    check(gate.begin() == null)
    gate.finish(third)
    check(next.closes == 1)
    val fourth = checkNotNull(gate.begin())
    check(gate.attach(fourth, AutoCloseable { throw java.io.IOException("test") }))
    gate.finish(fourth)
    checkNotNull(gate.begin()).let(gate::finish)
    println("CameraSessionGate: 18 assertions passed")
}
