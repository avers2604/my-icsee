package myicsee.core

fun main() {
    val assembler = HevcRtpAssembler()
    var seq = 65520
    fun send(ts: Long, flags: Int, bytes: Int, marker: Boolean, value: Byte = 7): HevcAccessUnit? {
        val raw = ByteArray(bytes + 3) { value }.apply {
            this[0] = 98; this[1] = 1; this[2] = (19 or flags).toByte()
        }
        val result = assembler.accept(HevcRtpPacket(seq, ts, marker, raw))
        seq = (seq + 1) and 65535
        raw.fill(0)
        return result
    }
    fun frame(ts: Long): ByteArray {
        repeat(47) { i -> check(send(ts, if (i == 0) 128 else 0, 1397, false) == null) }
        return send(ts, 64, 1397, true)!!.nals.single()
    }
    val first = frame(1)
    check(first.size == 67058 && first[0] == 38.toByte() && first[1] == 1.toByte())
    check(first.drop(2).all { it == 7.toByte() })
    val capacity = assembler.retainedFragmentCapacity
    check(capacity in first.size..131072)
    val second = frame(2)
    check(first !== second && first.contentEquals(second) && assembler.retainedFragmentCapacity == capacity)
    check(send(3, 128, 1397, false) == null)
    check(assembler.retainedFragmentCapacity == 0)
    check(send(4, 64, 1397, true) == null)
    check(assembler.retainedFragmentCapacity == capacity)
    val largeSize = HevcRtpAssembler.LIMIT - 4
    repeat(32) { i -> check(send(5, if (i == 0) 128 else 0, 65532, false) == null) }
    val large = send(5, 64, largeSize - 2 - 32 * 65532, true)!!
    check(large.discontinuity && large.nals.single().size == largeSize)
    check(assembler.retainedFragmentCapacity == 0)
    repeat(32) { i -> check(send(6, if (i == 0) 128 else 0, 65532, false) == null) }
    check(send(6, 64, largeSize - 2 - 32 * 65532 + 1, true) == null)
    check(assembler.retainedFragmentCapacity == 0)
    val recovery = assembler.accept(HevcRtpPacket(seq, 7, true, byteArrayOf(38,1,7)))!!
    check(recovery.discontinuity && first.drop(2).all { it == 7.toByte() })
    println("HEVC fragment reuse: ownership, bounded capacity, exact limit, oversize and recovery passed")
}
