package myicsee.core

/** A capture is bound to the originally approved network; loss is terminal. */
class PreviewNetworkGuard(
    private val expected: Any,
) {
    private var revoked = false

    @Synchronized fun check(actual: Any?): Boolean {
        if (actual != expected) revoked = true
        return !revoked
    }

    @Synchronized fun cancel() {
        revoked = true
    }
}
