package myicsee.core

fun main() {
    val ledger = DecoderFrameLedger(2)
    check(!ledger.record(1, 0, 100, 100))
    ledger.start(1)
    check(!ledger.record(1, -1, 100, 100))
    check(!ledger.record(1, 0, 101, 100))
    check(ledger.record(1, 0, 100, 100))
    check(ledger.record(1, 500000, 110, 110))
    check(!ledger.record(1, 500000, 111, 111))
    check(!ledger.record(1, 1000000, 112, 112)) // bounded pending entries
    check(ledger.consume(1, 500000, 120) == 110L) // reordered output
    check(ledger.consume(1, 500000, 121) == null)
    check(!ledger.record(1, 1000000, 122, 122)) // refused tags cannot be retried
    check(ledger.consume(1, 0, 600) == 100L) // exact expiry boundary
    check(!ledger.record(1, 1500000, 99, 600))
    check(ledger.record(1, 1500000, 600, 600))
    check(ledger.consume(1, 1500000, 1101) == null)
    check(ledger.record(1, 2000000, 1101, 1101))
    check(ledger.record(1, 2500000, 1102, 1102))
    check(ledger.record(1, 3000000, 1603, 1603)) // prune expired entries
    check(ledger.consume(1, 2000000, 1603) == null)
    check(ledger.consume(1, 3000000, 1603) == 1603L)
    check(ledger.record(1, 3500000, 1604, 1604))
    ledger.start(2)
    check(ledger.consume(1, 3500000, 1605) == null)
    check(ledger.record(2, 0, 1605, 1605))
    check(ledger.consume(2, 0, 1604) == null) // regression retires session
    check(!ledger.record(2, 500000, 1606, 1606))
    ledger.start(3)
    check(ledger.record(3, 0, 1700, 1700))
    ledger.stop()
    check(ledger.consume(3, 0, 1700) == null)
    check(!ledger.record(3, 1, 1701, 1701))
    check(runCatching { ledger.start(3) }.isFailure)
    check(runCatching { DecoderFrameLedger(0) }.isFailure)
    check(runCatching { DecoderFrameLedger(65) }.isFailure)
    println("Decoder frame ledger fixtures passed")
}
