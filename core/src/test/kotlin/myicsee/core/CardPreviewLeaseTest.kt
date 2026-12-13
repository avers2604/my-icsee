package myicsee.core

fun main() {
    val gate = CardPreviewLeaseGate()
    val first = checkNotNull(gate.tryAcquire())
    check(gate.tryAcquire() == null)
    first.close()
    val second = checkNotNull(gate.tryAcquire())
    first.close()
    check(gate.tryAcquire() == null)
    second.close()
    second.close()
    val third = checkNotNull(gate.tryAcquire())
    check(gate.tryAcquire() == null)
    val unrelated = CardPreviewLeaseGate()
    checkNotNull(unrelated.tryAcquire()).close()
    check(gate.tryAcquire() == null)
    third.close()
    checkNotNull(gate.tryAcquire()).close()
    println("CardPreviewLease: 9 checks passed")
}
