package myicsee.core

fun main() {
    val raw = byteArrayOf(128.toByte(), 224.toByte(), 0, 1, 0, 0, 0, 2, 0, 0, 0, 7, 38, 1, 5)
    val view = checkNotNull(RtpPayloadView.parse(raw, 96, 7))
    check(view.sequence == 1 && view.timestamp == 2L && view.marker && view.size == 3)
    check(view[0] == 38.toByte() && view[2] == 5.toByte())
    for (index in listOf(-1, 3, Int.MIN_VALUE, Int.MAX_VALUE)) {
        try { view[index]; error("Out-of-range index accepted") } catch (_: IndexOutOfBoundsException) {}
    }
    // Demonstrate aliasing explicitly: this is NOT an owned immutable frame.
    raw[12] = 40
    check(view[0] == 40.toByte())
    println("Borrowed RTP view index bounds and ownership contract passed")
}
