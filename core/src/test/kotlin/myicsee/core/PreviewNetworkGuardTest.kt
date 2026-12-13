package myicsee.core

fun main() {
    val a = "network-a"
    val b = "network-b"
    val first = PreviewNetworkGuard(a)
    check(first.check(a))
    check(first.check(String(charArrayOf('n','e','t','w','o','r','k','-','a'))))
    check(!first.check(b))
    check(!first.check(a))
    val lost = PreviewNetworkGuard(a)
    check(!lost.check(null))
    check(!lost.check(a))
    val cancelled = PreviewNetworkGuard(a)
    cancelled.cancel()
    check(!cancelled.check(a))
    val separate = PreviewNetworkGuard(b)
    check(separate.check(b))
    check(!separate.check(a))
    println("PreviewNetworkGuard: 9 checks passed")
}
