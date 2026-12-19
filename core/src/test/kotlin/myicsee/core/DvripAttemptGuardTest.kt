package myicsee.core

import myicsee.core.DvripAttemptGuard.State
import myicsee.core.DvripAttemptGuard.Status

fun main() {
    var now = 0L
    val guard = DvripAttemptGuard { now }
    check(guard.status("a") == Status(State.READY))
    check(guard.begin("a"))
    check(guard.status("a") == Status(State.ACTIVE))
    check(!guard.begin("a"))
    check(guard.begin("b"))
    guard.finish("b", 100)
    check(guard.status("b") == Status(State.READY))
    guard.finish("a", 205)
    check(guard.status("a") == Status(State.DENIED, 300, 205))
    check(!guard.begin("a"))
    now = 299_999
    check(guard.status("a") == Status(State.DENIED, 1, 205))
    check(!guard.begin("a"))
    now = 300_000
    check(guard.status("a") == Status(State.READY))
    check(guard.begin("a"))
    check(guard.status("a") == Status(State.ACTIVE))
    guard.finish("a", 203)
    check(guard.status("a") == Status(State.DENIED, 300, 203))
    check(!guard.begin("a"))
    now += 300_000
    check(guard.begin("a"))
    guard.finish("a", null)
    check(guard.status("a") == Status(State.NETWORK_ERROR, 10))
    now += 9_999
    check(guard.status("a") == Status(State.NETWORK_ERROR, 1))
    check(!guard.begin("a"))
    now++
    check(guard.status("a") == Status(State.READY))
    check(guard.begin("a"))
    guard.finish("a", 100)
    check(guard.begin("a"))
    guard.finish("a", 100)
    check(guard.status("a") == Status(State.READY))

    repeat(128) { check(guard.begin("device$it")) }
    check(guard.status("another") == Status(State.CAPACITY))
    guard.finish("device0", null)
    check(guard.status("another") == Status(State.CAPACITY))
    now += 10_000
    check(guard.status("another") == Status(State.READY))
    check(guard.begin("another"))
    now += 600_000
    check(guard.status("another") == Status(State.ACTIVE))
    check(!guard.begin("another"))
    guard.finish("another", 100)
    for (index in 1 until 128) guard.finish("device$index", 100)
    println("DVRIP guard checks passed")
}
