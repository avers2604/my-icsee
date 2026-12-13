package myicsee.core
fun main() {
    val policy = ActiveLens()
    check(policy.index == 0)
    check(!policy.select(1, false))
    check(policy.select(1, true))
    check(policy.index == 1)
    check(!policy.allowsDeviceCommands(true))
    check(!policy.select(2, true))
    check(!policy.select(1, true))
    policy.reset()
    check(policy.index == 0)
    check(policy.allowsDeviceCommands(true))
    check(policy.allowsDeviceCommands(false))
    check(policy.select(1, true))
    policy.reset()
    check(policy.index == 0)
    println("Active lens checks passed")
}
