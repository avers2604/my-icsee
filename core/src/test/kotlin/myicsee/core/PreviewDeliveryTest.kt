package myicsee.core

fun main() {
    val delivered = mutableListOf<Int?>()
    val discarded = mutableListOf<Int>()
    val gate = PreviewDelivery<Int>({ delivered.add(it) }, { discarded.add(it) })
    check(gate.complete(1))
    check(!gate.complete(2))
    gate.invalidate()
    gate.invalidate()
    gate.deliver()
    gate.deliver()
    check(delivered == listOf(null) && discarded == listOf(2, 1))
    check(!gate.complete(3))
    check(discarded == listOf(2, 1, 3))

    val normal = PreviewDelivery<Int>({ delivered.add(it) }, { discarded.add(it) })
    check(normal.complete(4))
    normal.deliver()
    normal.invalidate()
    check(delivered == listOf(null, 4) && discarded == listOf(2, 1, 3))

    val abandoned = PreviewDelivery<Int>({ error("Abandoned callback invoked") }, { discarded.add(it) })
    check(abandoned.complete(5))
    abandoned.abandon()
    abandoned.deliver()
    check(discarded.last() == 5)

    lateinit var recursive: PreviewDelivery<Int>
    var calls = 0
    recursive = PreviewDelivery({ value ->
        calls++
        check(value == 6)
        recursive.deliver()
        recursive.invalidate()
        check(!recursive.complete(7))
    }, { discarded.add(it) })
    recursive.deliver() // no completion yet
    check(recursive.complete(6))
    recursive.deliver()
    check(calls == 1 && discarded.last() == 7)

    val invalidatedEarly = PreviewDelivery<Int>({ delivered.add(it) }, { discarded.add(it) })
    invalidatedEarly.invalidate()
    check(invalidatedEarly.complete(8))
    invalidatedEarly.deliver()
    check(delivered.last() == null && discarded.last() == 8)
    println("Preview delivery: stale, duplicate, abandoned, reentrant and valid ownership checks passed")
}
