package myicsee.core
fun main() {
    check(ChannelPolicy.count(0, "2") == 2)
    check(ChannelPolicy.count(null, 10) == 10)
    check(ChannelPolicy.count(2L, 3) == 5)
    check(ChannelPolicy.count(null, null) == null)
    check(ChannelPolicy.count(0, 0) == null)
    check(ChannelPolicy.count(-1, 2) == null)
    check(ChannelPolicy.count("garbage", 2) == null)
    check(ChannelPolicy.count(1.0, 2) == null)
    check(ChannelPolicy.count(64, 1) == null)
    check(ChannelPolicy.count(true, 1) == null)
    check(ChannelPolicy.permits(null, 0))
    check(!ChannelPolicy.permits(null, 1))
    check(ChannelPolicy.permits(2, 1))
    check(!ChannelPolicy.permits(2, 2))
    check(!ChannelPolicy.permits(2, -1))
    println("Channel policy checks passed")
}
