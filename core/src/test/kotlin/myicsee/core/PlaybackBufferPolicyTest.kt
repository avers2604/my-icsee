package myicsee.core

fun main() {
    val mib = 1024 * 1024
    check(PlaybackBufferPolicy.targetBytes(1, false) == 16 * mib)
    check(PlaybackBufferPolicy.targetBytes(2, false) == 8 * mib)
    check(PlaybackBufferPolicy.targetBytes(1, true) == 4 * mib)
    check(PlaybackBufferPolicy.targetBytes(2, false) * 2 == PlaybackBufferPolicy.targetBytes(1, false))
    for ((streams, card) in listOf(0 to false, 3 to false, 2 to true, 0 to true, -1 to false)) {
        check(
            runCatching {
                PlaybackBufferPolicy.targetBytes(
                    streams,
                    card,
                )
            }.exceptionOrNull() is IllegalArgumentException,
        )
    }
    val local = PlaybackBufferPolicy.thresholds(remote = false)
    val remote = PlaybackBufferPolicy.thresholds(remote = true)
    for (limits in listOf(local, remote)) {
        check(limits.startMs in 1..limits.resumeMs)
        check(limits.resumeMs <= limits.minMs && limits.minMs <= limits.maxMs)
    }
    check(local.startMs == 200 && local.resumeMs == 500)
    check(remote.startMs == 500 && remote.resumeMs == 1000)
    check(local.maxMs < remote.maxMs)
    check(PlaybackBufferPolicy.lowLatency(1, card = false, remote = false, powerSave = false))
    check(!PlaybackBufferPolicy.lowLatency(1, card = false, remote = true, powerSave = false))
    check(!PlaybackBufferPolicy.lowLatency(2, card = false, remote = false, powerSave = false))
    check(!PlaybackBufferPolicy.lowLatency(1, card = true, remote = false, powerSave = false))
    check(!PlaybackBufferPolicy.lowLatency(1, card = false, remote = false, powerSave = true))
    println("PlaybackBufferPolicy checks passed")
}
