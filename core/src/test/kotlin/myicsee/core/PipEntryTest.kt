package myicsee.core

fun main() {
    var checks = 0
    for (mode in listOf(0, 1, 2, 4)) {
        for (flags in 0..15) {
            val dual = flags and 1 != 0
            val foreground = flags and 2 != 0
            val ready = flags and 4 != 0
            val transition = flags and 8 != 0
            check(PreviewLayoutPolicy.canEnterPip(mode, dual, foreground, ready, transition) ==
                (mode == 1 && flags == 6))
            checks++
        }
    }
    println("PiP entry policy: $checks combinations passed")
}
