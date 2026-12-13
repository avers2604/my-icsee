package myicsee.core

fun main() {
    var now = 0L
    val gate = LoginGate({ now })
    check(gate.begin())
    check(!gate.begin())
    gate.finish(LoginResult.LOCKED)
    check(!gate.begin())
    now = 299_999
    check(!gate.begin())
    now = 300_000
    check(gate.begin())
    gate.finish(LoginResult.REJECTED)
    check(!gate.begin())
    gate.credentialsChanged()
    check(gate.begin())
    gate.finish(LoginResult.SUCCESS)
    check(gate.begin())
    gate.finish(LoginResult.NETWORK_ERROR)
    check(!gate.begin())
    now += 10_000
    check(gate.begin())
    gate.finish(LoginResult.LOCKED)
    gate.credentialsChanged()
    check(!gate.begin())
    val capabilities = CapabilitySet(mapOf(Feature.VIDEO to Support.CONFIRMED, Feature.WHITE_LIGHT to Support.UNSUPPORTED))
    check(capabilities.available(Feature.VIDEO))
    check(!capabilities.available(Feature.WHITE_LIGHT))
    check(!capabilities.available(Feature.AUTO_TRACKING))
    println("Core checks passed")
}
