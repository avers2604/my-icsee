package myicsee.core

private const val HOST_LIMIT = 255
private const val MAX_HOSTS = 1024

/** Bounded per-host login state. Active, rejected and cooling-down gates are never evicted. */
class HostLoginRegistry(
    private val now: () -> Long,
    private val capacity: Int = 128,
) {
    private val gates = mutableMapOf<String, LoginGate>()

    init {
        require(capacity in 1..MAX_HOSTS)
    }

    @Synchronized fun begin(host: String): Boolean {
        if (host.isEmpty() || host.length > HOST_LIMIT) return false
        val gate = gates[host] ?: create(host) ?: return false
        return gate.begin()
    }

    private fun create(host: String): LoginGate? {
        if (gates.size == capacity) {
            val idle = gates.entries.firstOrNull { it.value.canDiscard() } ?: return null
            gates.remove(idle.key)
        }
        val gate = LoginGate(now)
        gates[host] = gate
        return gate
    }

    /** Exactly one finish for each successful begin, by the owner of that attempt. */
    @Synchronized fun finish(
        host: String,
        result: LoginResult,
    ) {
        val gate = checkNotNull(gates[host])
        gate.finish(result)
        if (gate.canDiscard()) gates.remove(host)
    }

    @Synchronized fun needsCredentials(host: String): Boolean = gates[host]?.needsCredentials() == true

    /** An explicit edit clears rejection for that host only. Active requests and timeouts are untouched. */
    @Synchronized fun credentialsChanged(host: String) {
        val gate = gates[host] ?: return
        if (!gate.needsCredentials()) return
        gate.credentialsChanged()
        if (gate.canDiscard()) gates.remove(host)
    }

    @Synchronized internal fun retainedCount(): Int = gates.size
}
