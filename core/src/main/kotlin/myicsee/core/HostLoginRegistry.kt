package myicsee.core

/** Bounded per-host login state. Active, rejected and cooling-down gates are never evicted. */
class HostLoginRegistry(private val now: () -> Long, private val capacity: Int = 128) {
    private val gates = mutableMapOf<String, LoginGate>()

    init {
        require(capacity in 1..1024)
    }

    @Synchronized fun begin(host: String): Boolean {
        if (host.isEmpty() || host.length > 255) return false
        val existing = gates[host]
        if (existing != null) return existing.begin()
        if (gates.size == capacity) {
            val idle = gates.entries.firstOrNull { it.value.canDiscard() } ?: return false
            gates.remove(idle.key)
        }
        val gate = LoginGate(now)
        gates[host] = gate
        return gate.begin()
    }

    /** Exactly one finish for each successful begin, by the owner of that attempt. */
    @Synchronized fun finish(host: String, result: LoginResult) {
        val gate = checkNotNull(gates[host])
        gate.finish(result)
        if (gate.canDiscard()) gates.remove(host)
    }

    @Synchronized internal fun retainedCount(): Int = gates.size
}
