package myicsee.core

fun main() {
    val short = RtspProbeLimits.short(2)
    check(short.hardDeadlineMs == 20_000L)
    val brief = DiagnosticRunBudget(short, 100)
    check(!brief.reached(100))
    brief.frame(); check(!brief.reached(100_000))
    brief.frame(); check(brief.reached(100_000))
    val extended = RtspProbeLimits.extended()
    check(extended.hardDeadlineMs == 135_000L && extended.maxFrames == 14_400)
    val long = DiagnosticRunBudget(extended, 10_000)
    check(!long.reached(129_999))
    check(long.reached(130_000))
    check(runCatching { long.reached(9_999) }.isFailure)
    val capped = DiagnosticRunBudget(RtspProbeLimits.short(1), 0)
    repeat(4096) { capped.read(65536) }
    check(runCatching { capped.read(1) }.isFailure)
    val packets = DiagnosticRunBudget(RtspProbeLimits.short(1), 0)
    repeat(65_536) { packets.read(1) }
    check(runCatching { packets.read(1) }.isFailure)
    check(runCatching { RtspProbeLimits.short(301) }.isFailure)
    check(runCatching { packets.read(-1) }.isFailure)
    println("Diagnostic run budget checks passed")
}
