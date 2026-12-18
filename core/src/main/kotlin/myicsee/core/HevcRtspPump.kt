package myicsee.core

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

private const val AUDIO_RTCP = 3
private const val BITS_PER_BYTE = 8
private const val BYTE_MASK = 255
private const val DRAIN_LIMIT = 64
private const val FORBIDDEN = 403
private const val HEX_RADIX = 16
private const val MIN_PACKET = 14
private const val SSRC_LAST = 11
private const val SSRC_OFFSET = 8
private const val UNAUTHORIZED = 401

class HevcTimedFrame(
    val unit: HevcDecodeUnit,
    val ptsUs: Long,
)

/** Single-owner, video and opt-in audio experimental pump. No sockets created here.
 * Caller must provide one approved connection, read/write deadlines, cancellation and a shared per-device login gate.
 */
class RtspLogin(
    val user: String,
    val password: String,
    val gate: LoginGate,
)

class HevcRtspPump(
    private val origin: String,
    private val login: RtspLogin,
    input: InputStream,
    private val output: OutputStream,
    private val active: () -> Boolean,
) {
    private val gate get() = login.gate
    private val reader = RtspWireReader(input, setOf(0, 1, 2, AUDIO_RTCP))
    private var used = false

    private fun fail(): Nothing = throw IOException("HEVC RTSP session failed")

    private fun checkActive() {
        if (!active()) fail()
    }

    private fun send(request: RtspRequest) {
        checkActive()
        output.write(request.bytes())
        output.flush()
        checkActive()
    }

    private fun response(): RtspWire.Response {
        checkActive()
        val r = reader.read() as? RtspWire.Response ?: fail()
        checkActive()
        return r
    }

    fun run(
        maxFrames: Int,
        onFrame: (HevcTimedFrame) -> Unit,
    ): Int = run(maxFrames, null, onFrame)

    fun run(
        maxFrames: Int,
        onAudio: ((G711AudioFrame) -> Unit)?,
        onFrame: (HevcTimedFrame) -> Unit,
    ): Int = runTimed(maxFrames, onAudio, null, onFrame)

    fun runTimed(
        maxFrames: Int,
        onAudio: ((G711AudioFrame) -> Unit)?,
        nowMs: (() -> Long)?,
        onFrame: (HevcTimedFrame) -> Unit,
    ): Int = runObserved(maxFrames, onAudio, nowMs, null, onFrame)

    /** Offset callback is diagnostic capture-time difference, not a playout correction. */
    fun runObserved(
        maxFrames: Int,
        onAudio: ((G711AudioFrame) -> Unit)?,
        nowMs: (() -> Long)?,
        onOffset: ((Long) -> Unit)?,
        onFrame: (HevcTimedFrame) -> Unit,
    ): Int = runLimited(RtspProbeLimits.short(maxFrames), onAudio, nowMs, onOffset, onFrame)

    /** Finite media loop; external owner must enforce the preset's hard deadline. */
    fun runLimited(
        limits: RtspProbeLimits,
        onAudio: ((G711AudioFrame) -> Unit)?,
        nowMs: (() -> Long)?,
        onOffset: ((Long) -> Unit)?,
        onFrame: (HevcTimedFrame) -> Unit,
    ): Int {
        require(limits.playDurationMs == null || nowMs != null)
        check(!used)
        used = true
        checkActive()
        if (!gate.begin()) fail()
        val listener = Listener(onAudio, nowMs, onOffset, onFrame)
        return RtspSession(origin, login.user, login.password).use { session ->
            Stream(session, listener, limits).execute()
        }
    }

    private class Listener(
        val onAudio: ((G711AudioFrame) -> Unit)?,
        val nowMs: (() -> Long)?,
        val onOffset: ((Long) -> Unit)?,
        val onFrame: (HevcTimedFrame) -> Unit,
    )

    private inner class Stream(
        val session: RtspSession,
        val listener: Listener,
        val limits: RtspProbeLimits,
    ) {
        private val nowMs = listener.nowMs
        private val onOffset = listener.onOffset
        private val onAudio = listener.onAudio
        private val onFrame = listener.onFrame
        private var loginActive = true
        private var result = LoginResult.NETWORK_ERROR
        private var ssrc: Long? = null
        private lateinit var tracks: HevcTracks
        private var audioDecoder: G711RtpDecoder? = null
        private var timing: RtcpAvObserver? = null
        private lateinit var budget: DiagnosticRunBudget
        private var keep: RtspKeepAlive? = null
        private var keepPending = false
        private val assembler = HevcRtpAssembler()
        private val recovery = HevcRecoveryGate()
        private val clock = Rtp90kClock()

        fun execute(): Int {
            try {
                configure()
                while (!reached() || keepPending) receive()
                return teardown()
            } finally {
                if (loginActive) gate.finish(result)
            }
        }

        private fun reached() = budget.reached(nowMs?.invoke() ?: 0L)

        private fun accept(r: RtspWire.Response): RtspOutcome {
            val outcome = session.accept(r.status, r.cseq, r.headers)
            if (outcome == RtspOutcome.FAILED &&
                r.status in setOf(UNAUTHORIZED, FORBIDDEN)
            ) {
                result = LoginResult.REJECTED
            }
            return outcome
        }

        private fun describe(): HevcTracks {
            send(session.describe())
            var description = response()
            var outcome = accept(description)
            if (outcome ==
                RtspOutcome.RETRY
            ) {
                send(session.describe())
                description = response()
                outcome = accept(description)
            }
            if (outcome != RtspOutcome.OK) fail()
            return HevcSdp.parse(origin, description.headers["content-base"], description.body) ?: fail()
        }

        private fun configure() {
            tracks = describe()
            send(session.setup(tracks.video.control))
            val setup = response()
            if (accept(setup) != RtspOutcome.OK) fail()
            ssrc = transportSsrc(setup)
            val audio = tracks.audio
            if (onAudio != null && audio != null) {
                send(session.setupAudio(audio.control))
                val audioSetup = response()
                if (accept(audioSetup) != RtspOutcome.OK) fail()
                audioDecoder = G711RtpDecoder(audio.payload, audio.codec, transportSsrc(audioSetup))
            }
            val playStarted = nowMs?.invoke()
            send(session.play())
            if (accept(response()) != RtspOutcome.OK) fail()
            keep = playStarted?.let { RtspKeepAlive(session.sessionTimeoutSeconds, it) }
            gate.finish(LoginResult.SUCCESS)
            loginActive = false
            if (tracks.parameterSets.isNotEmpty()) recovery.accept(HevcAccessUnit(0L, tracks.parameterSets, false))
            if (onOffset != null && nowMs != null && audioDecoder != null) timing = RtcpAvObserver()
            budget = DiagnosticRunBudget(limits, nowMs?.invoke() ?: 0L)
        }

        private fun maintain(keep: RtspKeepAlive) {
            val now = checkNotNull(nowMs).invoke()
            when (keep.action(now)) {
                KeepAliveAction.EXPIRED -> fail()
                KeepAliveAction.SEND ->
                    if (!reached()) {
                        keep.sent(now)
                        send(session.keepAlive())
                        keepPending =
                            true
                    }
                KeepAliveAction.WAIT -> Unit
            }
        }

        private fun receive() {
            checkActive()
            val keep = this.keep
            if (keep != null) maintain(keep)
            val incoming = reader.read() ?: fail()
            checkActive()
            budget.read(
                when (incoming) {
                    is RtspWire.Response -> incoming.body.size
                    is RtspWire.Packet -> incoming.bytes.size
                },
            )
            if (keep != null && keep.action(checkNotNull(nowMs).invoke()) == KeepAliveAction.EXPIRED) fail()
            if (incoming is RtspWire.Response) {
                if (!keepPending || keep == null) fail()
                if (accept(incoming) != RtspOutcome.OK || !keep.acknowledge(checkNotNull(nowMs).invoke())) {
                    fail()
                }
                keepPending = false
                return
            }
            channels.dispatch(incoming as? RtspWire.Packet ?: fail())
        }

        private val channels = Channels()

        private inner class Channels {
            fun dispatch(packet: RtspWire.Packet) {
                val decoder = audioDecoder
                when {
                    reached() -> if (packet.channel > 1 && decoder == null) fail()
                    packet.channel == 1 || packet.channel == AUDIO_RTCP && decoder != null -> report(packet)
                    packet.channel == 2 && decoder != null -> audio(packet, decoder)
                    else -> video(packet)
                }
            }

            private fun report(packet: RtspWire.Packet) {
                val timing = timing ?: return
                val now = nowMs?.invoke() ?: return
                if (timing.report(packet.channel, packet.bytes, now)) timing.offsetUs(now)?.let { onOffset?.invoke(it) }
            }

            private fun audio(
                packet: RtspWire.Packet,
                audioDecoder: G711RtpDecoder,
            ) {
                val timing = timing
                val frame = audioDecoder.accept(packet.bytes) ?: return
                if (budget.frames == 0) return
                if (timing != null && nowMs != null) {
                    val source = audioDecoder.sourceSsrc
                    val timestamp = audioDecoder.lastRtpTimestamp
                    val now = nowMs()
                    if (source != null && timestamp != null && timing.sample(2, source, timestamp, now)) {
                        timing.offsetUs(now)?.let { onOffset?.invoke(it) }
                    }
                }
                checkActive()
                onAudio?.invoke(frame)
                checkActive()
            }

            private fun video(packet: RtspWire.Packet) {
                val timing = timing
                if (packet.channel != 0 || packet.bytes.size < MIN_PACKET) fail()
                val observed =
                    (SSRC_OFFSET..SSRC_LAST).fold(0L) { n, i ->
                        (n shl BITS_PER_BYTE) or
                            (packet.bytes[i].toLong() and BYTE_MASK.toLong())
                    }
                val parsed = HevcRtpPacket.parse(packet.bytes, tracks.video.payload, ssrc ?: observed) ?: fail()
                if (ssrc == null) ssrc = observed
                val access = assembler.accept(parsed) ?: return
                if (access.discontinuity) timing?.reset()
                val unit = recovery.accept(access) ?: return
                val pts = clock.ptsUs(unit.timestamp) ?: fail()
                if (timing != null && nowMs != null) timing.sample(0, observed, unit.timestamp, nowMs())
                checkActive()
                onFrame(HevcTimedFrame(unit, pts))
                checkActive()
                budget.frame()
            }
        }

        private fun teardown(): Int {
            if (budget.frames == 0) fail()
            send(session.teardown())
            // A few packets can be in flight while TEARDOWN is acknowledged.
            repeat(DRAIN_LIMIT) {
                checkActive()
                when (val next = reader.read()) {
                    is RtspWire.Response -> {
                        if (accept(next) != RtspOutcome.OK) fail()
                        return budget.frames
                    }
                    is RtspWire.Packet -> if (next.channel > 1 && audioDecoder == null) fail() else Unit
                    null -> fail()
                }
            }
            fail()
        }
    }

    private fun transportSsrc(setup: RtspWire.Response): Long? =
        setup.headers["transport"]?.let {
            Regex(
                "(?:^|;)ssrc=([0-9a-f]{8})(?:;|$)",
                RegexOption.IGNORE_CASE,
            ).find(it)?.groupValues?.get(1)?.toLongOrNull(HEX_RADIX)
        }
}
