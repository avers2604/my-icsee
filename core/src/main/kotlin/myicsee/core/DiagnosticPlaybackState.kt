package myicsee.core

enum class DiagnosticResult { NONE, ENDED, FAILED }

/** Main-thread callback admission for a finite, single-use diagnostic session. */
class DiagnosticPlaybackState {
    private var started = false
    private var closed = false
    private var finished = false
    private var firstFrame = false

    fun start(): Boolean {
        if (started || closed) return false
        started = true
        return true
    }

    fun acceptsEvents() = started && !closed && !finished

    fun rendered(): Boolean {
        if (!acceptsEvents() || firstFrame) return false
        firstFrame = true
        return true
    }

    fun finish(success: Boolean): DiagnosticResult {
        if (!acceptsEvents()) return DiagnosticResult.NONE
        finished = true
        return if (success && firstFrame) DiagnosticResult.ENDED else DiagnosticResult.FAILED
    }

    fun close() {
        closed = true
    }
}
