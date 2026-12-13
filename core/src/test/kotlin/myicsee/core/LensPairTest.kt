package myicsee.core
fun main() {
    check(LensPair.eligible("profile1", "source1", "profile2", "source2"))
    check(!LensPair.eligible("main", "source1", "sub", "source1"))
    check(!LensPair.eligible("main", "", "sub", "source2"))
    check(!LensPair.eligible("main", "source1", "main", "source2"))
    check(!LensPair.eligible("main", "source1", "sub", "source\n2"))
    check(!LensPair.eligible("main", "source1", "sub", "a".repeat(129)))
    println("Lens pair checks passed")
}
