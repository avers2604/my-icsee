package myicsee.core

fun main() {
    val gate = DiagnosticSurfaceGate()
    check(gate.begin() == null)
    gate.resume()
    check(gate.begin() == null)
    gate.surfaceReady()
    val first = gate.begin()!!
    check(gate.accepts(first) && gate.begin() == null)
    gate.surfaceLost()
    check(!gate.accepts(first) && gate.busy())
    gate.surfaceReady()
    check(gate.begin() == null)
    check(gate.finish(first))
    val second = gate.begin()!!
    check(!gate.finish(first) && gate.accepts(second))
    gate.pause()
    gate.resume()
    check(!gate.accepts(second) && gate.begin() == null)
    check(gate.finish(second))
    val third = gate.begin()!!
    gate.cancel()
    check(!gate.accepts(third) && gate.busy())
    check(gate.finish(third))
    gate.dispose()
    gate.resume()
    gate.surfaceReady()
    check(gate.begin() == null)
    println("Diagnostic surface lifecycle checks passed")
}
