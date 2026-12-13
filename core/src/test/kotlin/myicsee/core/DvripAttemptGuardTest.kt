package myicsee.core
fun main() {
    var now = 0L
    val guard = DvripAttemptGuard { now }
    check(guard.begin("a"))
    check(!guard.begin("a"))
    check(guard.begin("b"))
    guard.finish("b", 100)
    guard.finish("a", 205)
    check(!guard.begin("a"))
    now = 299_999
    check(!guard.begin("a"))
    now = 300_000
    check(guard.begin("a"))
    guard.finish("a", 203)
    check(!guard.begin("a"))
    now += 300_000
    check(guard.begin("a"))
    guard.finish("a", null)
    now += 9_999
    check(!guard.begin("a"))
    now++
    check(guard.begin("a"))
    guard.finish("a", 100)
    check(guard.begin("a"))
    guard.finish("a", 100)
    println("DVRIP guard checks passed")
}
