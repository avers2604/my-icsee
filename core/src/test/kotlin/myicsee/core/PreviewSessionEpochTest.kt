package myicsee.core

fun main() {
    val epochs = PreviewSessionEpoch()
    val first = epochs.begin()
    check(epochs.isCurrent(first))
    epochs.invalidate()
    check(!epochs.isCurrent(first))
    val second = epochs.begin()
    check(!epochs.isCurrent(first) && epochs.isCurrent(second))
    val third = epochs.begin()
    check(!epochs.isCurrent(second) && epochs.isCurrent(third))
    val other = PreviewSessionEpoch().begin()
    check(!epochs.isCurrent(other))
    epochs.invalidate()
    epochs.invalidate()
    check(!epochs.isCurrent(third))
    println("Preview session epochs: replacement, invalidation and foreign token checks passed")
}
